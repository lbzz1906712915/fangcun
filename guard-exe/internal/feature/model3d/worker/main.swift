// 多角度照片/视频 → 抽帧（视频按画面变化均分，适应转盘转速不均）→ USDZ（系统 PhotogrammetrySession）→ 原始 OBJ/STL（ModelIO）。
// 只经 stdout 输出一行一个 JSON 事件，进度和阶段由守护转发给 H5。
import AVFoundation
import Foundation
import ImageIO
import ModelIO
import RealityKit
import UniformTypeIdentifiers

let stdoutLock = NSLock()

func emit(_ obj: [String: Any]) {
    stdoutLock.lock()
    defer { stdoutLock.unlock() }
    guard let data = try? JSONSerialization.data(withJSONObject: obj, options: []),
          var line = String(data: data, encoding: .utf8) else { return }
    line += "\n"
    FileHandle.standardOutput.write(Data(line.utf8))
}

func fail(_ message: String) -> Never {
    emit(["event": "error", "message": message])
    exit(1)
}

func stageName(_ stage: PhotogrammetrySession.Output.ProcessingStage?) -> String {
    guard let stage else { return "" }
    switch stage {
    case .preProcessing: return "preprocessing"
    case .imageAlignment: return "alignment"
    case .pointCloudGeneration: return "pointcloud"
    case .meshGeneration: return "mesh"
    case .textureMapping: return "texture"
    case .optimization: return "optimization"
    default: return "\(stage)"
    }
}

func detailFrom(_ raw: String) -> PhotogrammetrySession.Request.Detail {
    switch raw {
    case "reduced", "fast": return .reduced
    case "full", "fine": return .full
    default: return .medium
    }
}

let imageExts: Set<String> = ["jpg", "jpeg", "png", "heic", "heif", "tif", "tiff"]
let videoExts: Set<String> = ["mp4", "mov", "m4v"]

struct FrameCandidate {
    let time: CMTime
    let sharpness: Double
}

/// 缩到指定尺寸的灰度像素，用来算清晰度和画面变化。
func grayPixels(_ image: CGImage, width: Int, height: Int) -> [UInt8]? {
    var pixels = [UInt8](repeating: 0, count: width * height)
    let space = CGColorSpaceCreateDeviceGray()
    let ok = pixels.withUnsafeMutableBytes { buf -> Bool in
        guard let ctx = CGContext(
            data: buf.baseAddress, width: width, height: height,
            bitsPerComponent: 8, bytesPerRow: width, space: space,
            bitmapInfo: CGImageAlphaInfo.none.rawValue
        ) else { return false }
        ctx.interpolationQuality = .medium
        ctx.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        return true
    }
    return ok ? pixels : nil
}

/// Laplacian 方差越大越清晰：用来把运动模糊的帧压下去。
func sharpnessScore(_ image: CGImage) -> Double {
    let w = 320
    let h = max(1, Int(round(Double(image.height) / Double(image.width) * Double(w))))
    guard w > 3, h > 3, let gray = grayPixels(image, width: w, height: h) else { return 0 }
    var sum = 0.0
    var sumSq = 0.0
    var count = 0.0
    for y in 1..<(h - 1) {
        for x in 1..<(w - 1) {
            let i = y * w + x
            let v = 4.0 * Double(gray[i])
                - Double(gray[i - 1]) - Double(gray[i + 1])
                - Double(gray[i - w]) - Double(gray[i + w])
            sum += v
            sumSq += v * v
            count += 1
        }
    }
    guard count > 0 else { return 0 }
    let mean = sum / count
    return max(0, sumSq / count - mean * mean)
}

func writeJPEG(_ image: CGImage, to url: URL, quality: Double) -> Bool {
    guard let dest = CGImageDestinationCreateWithURL(url as CFURL, UTType.jpeg.identifier as CFString, 1, nil) else {
        return false
    }
    CGImageDestinationAddImage(dest, image, [kCGImageDestinationLossyCompressionQuality: quality] as CFDictionary)
    return CGImageDestinationFinalize(dest)
}

/// 转盘视频抽帧：在约 12fps 的候选帧里算清晰度，按时间段均分，
/// 每个时间段取最清晰的一帧，保证转得多快都能覆盖整圈且不夹带模糊帧。
func extractFrames(video: URL, outDir: URL, prefix: String, limit: Int, log: @escaping (String) -> Void) async throws -> Int {
    let asset = AVURLAsset(url: video)
    let duration = try await asset.load(.duration)
    let seconds = CMTimeGetSeconds(duration)
    guard seconds.isFinite, seconds > 0.3, limit >= 4 else { return 0 }

    let target = min(limit, 180, max(24, Int((seconds * 10.0).rounded())))
    let candidateCount = min(480, max(target + 12, Int((seconds * 12.0).rounded())))
    let analysis = AVAssetImageGenerator(asset: asset)
    analysis.appliesPreferredTrackTransform = true
    analysis.maximumSize = CGSize(width: 480, height: 480)
    let tol = CMTime(seconds: 0.03, preferredTimescale: 600)
    analysis.requestedTimeToleranceBefore = tol
    analysis.requestedTimeToleranceAfter = tol

    var candidates: [FrameCandidate] = []
    candidates.reserveCapacity(candidateCount)
    for i in 0..<candidateCount {
        let t = seconds * (Double(i) + 0.5) / Double(candidateCount)
        let time = CMTime(seconds: t, preferredTimescale: 600)
        do {
            let image = try await analysis.image(at: time).image
            candidates.append(FrameCandidate(time: time, sharpness: sharpnessScore(image)))
        } catch {
            continue
        }
        if i % 24 == 0 {
            emit(["event": "stage", "stage": "extracting", "progress": Double(i) / Double(candidateCount) * 0.1])
        }
    }
    guard candidates.count >= 4 else { return 0 }

    var chosen = [FrameCandidate?](repeating: nil, count: target)
    for cand in candidates {
        let idx = min(target - 1, max(0, Int(floor(CMTimeGetSeconds(cand.time) / seconds * Double(target)))))
        if let old = chosen[idx], old.sharpness >= cand.sharpness { continue }
        chosen[idx] = cand
    }
    var selected: [FrameCandidate] = []
    selected.reserveCapacity(target)
    for i in 0..<target {
        if let c = chosen[i] {
            selected.append(c)
        } else {
            // 候选帧缺失时用时段中点兜底
            let center = seconds * (Double(i) + 0.5) / Double(target)
            let nearest = candidates.min { abs(CMTimeGetSeconds($0.time) - center) < abs(CMTimeGetSeconds($1.time) - center) }
            if let n = nearest, !selected.contains(where: { CMTimeGetSeconds($0.time) == CMTimeGetSeconds(n.time) }) {
                selected.append(n)
            }
        }
    }
    selected.sort { CMTimeGetSeconds($0.time) < CMTimeGetSeconds($1.time) }

    let full = AVAssetImageGenerator(asset: asset)
    full.appliesPreferredTrackTransform = true
    full.maximumSize = CGSize(width: 2000, height: 2000)
    full.requestedTimeToleranceBefore = tol
    full.requestedTimeToleranceAfter = tol
    var count = 0
    for (idx, cand) in selected.enumerated() {
        do {
            let image = try await full.image(at: cand.time).image
            let outURL = outDir.appendingPathComponent(String(format: "%@_%03d.jpg", prefix, idx + 1))
            if writeJPEG(image, to: outURL, quality: 0.92) { count += 1 }
        } catch {
            continue
        }
    }
    log("视频「\(video.lastPathComponent)」\(String(format: "%.1f", seconds)) 秒：候选 \(candidates.count) 帧，按段取最清晰帧 \(count) 张")
    return count
}

func prepareFrames(from inputDir: URL, into framesDir: URL) async -> (images: Int, videos: Int, videoFrames: Int) {
    let maxFramesTotal = 180
    let fm = FileManager.default
    try? fm.removeItem(at: framesDir)
    _ = try? fm.createDirectory(at: framesDir, withIntermediateDirectories: true)
    let entries = (try? fm.contentsOfDirectory(at: inputDir, includingPropertiesForKeys: nil)) ?? []
    let urls = entries.filter { !$0.hasDirectoryPath && !$0.lastPathComponent.hasPrefix(".") }
        .sorted { $0.lastPathComponent < $1.lastPathComponent }
    var images = 0
    var videos = 0
    var videoFrames = 0
    // 先收照片（备用），再按剩余额度给视频抽帧，总帧数控制在 90 张以内。
    for url in urls where imageExts.contains(url.pathExtension.lowercased()) {
        let dst = framesDir.appendingPathComponent(url.lastPathComponent)
        if (try? fm.copyItem(at: url, to: dst)) != nil { images += 1 }
    }
    let videoURLs = urls.filter { videoExts.contains($0.pathExtension.lowercased()) }
    for (idx, url) in videoURLs.enumerated() {
        let remain = maxFramesTotal - images - videoFrames
        if remain < 4 { break }
        let left = videoURLs.count - idx
        let budget = max(4, remain / left)
        videos += 1
        do {
            let got = try await extractFrames(video: url, outDir: framesDir, prefix: "video\(videos)", limit: budget) { msg in
                emit(["event": "log", "message": msg])
            }
            videoFrames += got
        } catch {
            emit(["event": "log", "message": "视频「\(url.lastPathComponent)」抽帧失败：\(error.localizedDescription)"])
        }
    }
    return (images, videos, videoFrames)
}

// 纯 CPU 软件光栅化的转盘预览：不依赖 WebGL，手机 WebView 只负责显示普通图片。
struct PreviewTri {
    var a: SIMD3<Float>
    var b: SIMD3<Float>
    var c: SIMD3<Float>
}

func loadPreviewTris(_ path: URL) throws -> ([PreviewTri], SIMD3<Float>, SIMD3<Float>) {
    let data = try Data(contentsOf: path)
    guard data.count >= 84 else { throw NSError(domain: "preview", code: 1, userInfo: [NSLocalizedDescriptionKey: "STL 过短"]) }
    return try data.withUnsafeBytes { raw -> ([PreviewTri], SIMD3<Float>, SIMD3<Float>) in
        func readF(_ off: Int) -> Float {
            let bits = UInt32(raw[off]) | (UInt32(raw[off + 1]) << 8) | (UInt32(raw[off + 2]) << 16) | (UInt32(raw[off + 3]) << 24)
            return Float(bitPattern: bits)
        }
        let n = Int(UInt32(raw[80]) | (UInt32(raw[81]) << 8) | (UInt32(raw[82]) << 16) | (UInt32(raw[83]) << 24))
        guard n > 0, data.count >= 84 + n * 50 else { throw NSError(domain: "preview", code: 2, userInfo: [NSLocalizedDescriptionKey: "STL 面数无效"]) }
        var tris: [PreviewTri] = []
        tris.reserveCapacity(n)
        var lo = SIMD3<Float>(repeating: .greatestFiniteMagnitude)
        var hi = SIMD3<Float>(repeating: -.greatestFiniteMagnitude)
        for i in 0..<n {
            let base = 84 + i * 50 + 12
            var v: [SIMD3<Float>] = []
            for k in 0..<3 {
                let o = base + k * 12
                let p = SIMD3<Float>(readF(o), readF(o + 4), readF(o + 8))
                v.append(p)
                lo = simd_min(lo, p)
                hi = simd_max(hi, p)
            }
            tris.append(PreviewTri(a: v[0], b: v[1], c: v[2]))
        }
        return (tris, lo, hi)
    }
}

@discardableResult
func renderPreview(stl: URL, outDir: URL, frames: Int = 16, size: Int = 256) throws -> Int {
    let (tris, lo, hi) = try loadPreviewTris(stl)
    let center = (lo + hi) * 0.5
    let extent = max(hi.x - lo.x, max(hi.y - lo.y, hi.z - lo.z))
    let unit = extent > 0 ? 2.0 / extent : 1.0
    let w = size, h = size
    let span = Float(size) * 0.5 * 0.86
    let cosP = cos(Float(0.34)), sinP = sin(Float(0.34))
    let light = simd_normalize(SIMD3<Float>(-0.45, 0.62, 0.64))
    let baseR: Float = 196, baseG: Float = 213, baseB: Float = 228
    var written = 0
    for f in 0..<frames {
        let theta = Float(f) * (2 * Float.pi / Float(frames))
        let cosT = cos(theta), sinT = sin(theta)
        var pixels = [UInt8](repeating: 0, count: w * h * 4)
        for i in 0..<(w * h) {
            pixels[i * 4] = 20; pixels[i * 4 + 1] = 24; pixels[i * 4 + 2] = 31; pixels[i * 4 + 3] = 255
        }
        var zbuf = [Float](repeating: -1e9, count: w * h)

        for tri in tris {
            // 归一化、绕 Y 旋转、再抬一点俯角
            let p0 = (tri.a - center) * unit
            let p1 = (tri.b - center) * unit
            let p2 = (tri.c - center) * unit
            func view(_ p: SIMD3<Float>) -> SIMD3<Float> {
                let x1 = p.x * cosT - p.z * sinT
                let z1 = p.x * sinT + p.z * cosT
                let y2 = p.y * cosP - z1 * sinP
                let z2 = p.y * sinP + z1 * cosP
                return SIMD3<Float>(x1, y2, z2)
            }
            let q0 = view(p0), q1 = view(p1), q2 = view(p2)
            let sx0 = Float(w) * 0.5 + q0.x * span, sy0 = Float(h) * 0.5 - q0.y * span
            let sx1 = Float(w) * 0.5 + q1.x * span, sy1 = Float(h) * 0.5 - q1.y * span
            let sx2 = Float(w) * 0.5 + q2.x * span, sy2 = Float(h) * 0.5 - q2.y * span
            let area = (sx1 - sx0) * (sy2 - sy0) - (sx2 - sx0) * (sy1 - sy0)
            if abs(area) < 0.01 { continue }
            let minX = max(0, Int(floor(min(sx0, min(sx1, sx2)))))
            let maxX = min(w - 1, Int(ceil(max(sx0, max(sx1, sx2)))))
            let minY = max(0, Int(floor(min(sy0, min(sy1, sy2)))))
            let maxY = min(h - 1, Int(ceil(max(sy0, max(sy1, sy2)))))
            if minX > maxX || minY > maxY { continue }
            let invArea = 1.0 / area
            // 面片法线在视图空间里算，双面受光
            let nrm = simd_normalize(simd_cross(q1 - q0, q2 - q0))
            let shade = 0.28 + 0.72 * abs(simd_dot(nrm, light))
            let r = UInt8(max(0, min(255, baseR * shade)))
            let g = UInt8(max(0, min(255, baseG * shade)))
            let b = UInt8(max(0, min(255, baseB * shade)))
            for py in minY...maxY {
                let fy = Float(py) + 0.5
                for px in minX...maxX {
                    let fx = Float(px) + 0.5
                    let w0 = ((sx1 - fx) * (sy2 - fy) - (sx2 - fx) * (sy1 - fy)) * invArea
                    let w1 = ((sx2 - fx) * (sy0 - fy) - (sx0 - fx) * (sy2 - fy)) * invArea
                    let w2 = 1.0 - w0 - w1
                    if w0 < -0.001 || w1 < -0.001 || w2 < -0.001 { continue }
                    let z = w0 * q0.z + w1 * q1.z + w2 * q2.z
                    let idx = py * w + px
                    if z > zbuf[idx] {
                        zbuf[idx] = z
                        pixels[idx * 4] = r; pixels[idx * 4 + 1] = g; pixels[idx * 4 + 2] = b
                    }
                }
            }
        }
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let provider = CGDataProvider(data: Data(pixels) as CFData)!
        guard let cg = CGImage(
            width: w, height: h, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: w * 4,
            space: colorSpace, bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
            provider: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent
        ) else { continue }
        let outURL = outDir.appendingPathComponent(String(format: "preview_%02d.jpg", f))
        if writeJPEG(cg, to: outURL, quality: 0.82) { written += 1 }
    }
    return written
}

@main
struct Worker {
    static func main() async {
        let args = CommandLine.arguments
        // 单独给旧任务补预览：model3d-worker --preview <raw.stl> <job-dir>
        if args.count >= 4 && args[1] == "--preview" {
            do {
                let outDir = URL(fileURLWithPath: args[3])
                try FileManager.default.createDirectory(at: outDir, withIntermediateDirectories: true)
                let n = try renderPreview(stl: URL(fileURLWithPath: args[2]), outDir: outDir)
                print("preview frames \(n)")
                exit(0)
            } catch {
                fail("生成预览失败：\(error.localizedDescription)")
            }
        }
        guard args.count >= 4 else {
            fail("用法: model3d-worker <input-dir> <out-dir> <reduced|medium|full>")
        }
        let inputDir = URL(fileURLWithPath: args[1])
        let outDir = URL(fileURLWithPath: args[2])
        let detail = detailFrom(args[3])

        do {
            try FileManager.default.createDirectory(at: outDir, withIntermediateDirectories: true)
            let usdz = outDir.appendingPathComponent("result.usdz")
            try? FileManager.default.removeItem(at: usdz)

            emit(["event": "stage", "stage": "extracting", "progress": 0.0])
            let framesDir = outDir.appendingPathComponent("frames")
            let prepared = await prepareFrames(from: inputDir, into: framesDir)
            let frameCount = prepared.images + prepared.videoFrames
            guard frameCount > 0 else { fail("没有可用的照片或视频帧") }
            emit(["event": "log", "message": "可用图像 \(frameCount) 张（照片 \(prepared.images) 张，视频 \(prepared.videos) 段选出 \(prepared.videoFrames) 帧）"])

            var cfg = PhotogrammetrySession.Configuration()
            cfg.sampleOrdering = .sequential
            cfg.featureSensitivity = .high
            cfg.isObjectMaskingEnabled = true
            let session = try PhotogrammetrySession(input: framesDir, configuration: cfg)

            emit(["event": "stage", "stage": "preparing", "progress": 0.0])
            try session.process(requests: [.modelFile(url: usdz, detail: detail)])

            var completed = false
            var lastProgressAt = Date.distantPast
            outputs: for try await out in session.outputs {
                switch out {
                case .requestProgress(_, let fraction):
                    let now = Date()
                    if now.timeIntervalSince(lastProgressAt) >= 0.25 || fraction >= 1.0 {
                        lastProgressAt = now
                        emit(["event": "progress", "progress": fraction])
                    }
                case .requestProgressInfo(_, let info):
                    var row: [String: Any] = [
                        "event": "stage",
                        "stage": stageName(info.processingStage),
                    ]
                    if let eta = info.estimatedRemainingTime { row["etaSeconds"] = eta }
                    emit(row)
                case .requestComplete(_, let result):
                    if case .modelFile(let url) = result {
                        emit(["event": "model", "path": url.path])
                        completed = true
                    }
                case .requestError(_, let err):
                    fail("重建失败：\(err.localizedDescription)（\(String(reflecting: err))）")
                case .processingComplete:
                    if completed { break outputs }
                case .processingCancelled:
                    fail("重建已取消")
                case .invalidSample(let id, let reason):
                    emit(["event": "log", "message": "跳过无法使用的图像 #\(id)：\(reason)"])
                case .skippedSample(let id):
                    emit(["event": "log", "message": "跳过图像 #\(id)"])
                case .automaticDownsampling:
                    emit(["event": "log", "message": "图像分辨率较高，系统自动降采样处理"])
                default:
                    break
                }
                if completed && session.isProcessing == false { break outputs }
            }
            guard completed, FileManager.default.fileExists(atPath: usdz.path) else {
                fail("没有产出模型文件")
            }

            emit(["event": "stage", "stage": "converting", "progress": 1.0])
            let asset = MDLAsset(url: usdz)
            let objURL = outDir.appendingPathComponent("raw.obj")
            let stlURL = outDir.appendingPathComponent("raw.stl")
            try? FileManager.default.removeItem(at: objURL)
            try? FileManager.default.removeItem(at: stlURL)
            try asset.export(to: objURL)
            try asset.export(to: stlURL)
            let previewCount = (try? renderPreview(stl: stlURL, outDir: outDir)) ?? 0
            if previewCount > 0 { emit(["event": "log", "message": "已生成 \(previewCount) 张转盘预览图"]) }
            let bb = asset.boundingBox
            func floats(_ v: SIMD3<Float>) -> [Double] { [Double(v.x), Double(v.y), Double(v.z)] }
            emit([
                "event": "done",
                "usdz": usdz.path,
                "obj": objURL.path,
                "stl": stlURL.path,
                "frames": frameCount,
                "bbox": [
                    "min": floats(bb.minBounds),
                    "max": floats(bb.maxBounds),
                ],
            ])
        } catch {
            fail("重建失败：\(error.localizedDescription)（\(String(reflecting: error))）")
        }
    }
}
