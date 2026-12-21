import contextlib
import json
import os
import pathlib
import sys
import wave

# 权重已经在本地缓存里就按离线起：hf-mirror 的元数据校验一次要七十多秒，
# 而这 77 秒正好落在「松手到出字」之间，表现出来就是一直转写、不出字。
_model = sys.argv[1]
_snap = (pathlib.Path(os.environ.get('HF_HOME') or pathlib.Path.home() / '.cache' / 'huggingface')
         / 'hub' / ('models--' + _model.replace('/', '--')) / 'snapshots')
if _snap.is_dir() and any(_snap.iterdir()):
    os.environ.setdefault('HF_HUB_OFFLINE', '1')

import mlx.core as mx
import numpy as np

# 有声时长的下限：实测最短单字「好」240ms，各类噪声（静音、白噪声、嗡声、
# 音乐）一律 0ms，取 120ms 留一倍余量。
MIN_VOICED_MS = 120
FRAME_MS = 30

def voiced_ms(wav):
    """有声时长：按 30ms 帧算能量，取相对底噪与峰值的阈值，说话帧累加毫秒。"""
    with wave.open(str(wav), 'rb') as handle:
        if handle.getnchannels() != 1 or handle.getsampwidth() != 2:
            return None
        frames = handle.readframes(handle.getnframes())
        rate = handle.getframerate()
    pcm = np.frombuffer(frames, dtype='<i2').astype(np.float64) / 32768.0
    size = max(1, rate * FRAME_MS // 1000)
    count = len(pcm) // size
    if count < 3:
        return 0
    blocks = pcm[:count * size].reshape(count, size)
    db = 20.0 * np.log10(np.maximum(np.sqrt((blocks ** 2).mean(axis=1)), 1e-9))
    floor, peak = float(np.percentile(db, 20)), float(np.percentile(db, 95))
    threshold = max(peak - 20.0, floor + 6.0)
    return int((db > threshold).sum()) * FRAME_MS


def _qwen3():
    """Qwen3-ASR（1.7B）：热词既折进 system_prompt，也给热词的 token 加 logits 偏置。

    为什么两样都要（2026-12-06 实测定）：system_prompt 只是软提示，压不住同音字——
    「会话」已经写在提示里，模型照样吐「绘画」（51 句合成语音，不加偏置 CER 0.59%，
    两处错全是会话→绘画）。偏置必须按整词编出来的 token 加，只加首字无效。

    三道闸门是 51 句全对（CER 0.00%）与防跑飞的来源，缺一则出已知反例：
    - 偏置 +8：+5/+6 仍有 1 句「绘画」，+8 才清零；再大（+9 起）会零散地冒出
      「方方型」「组件库库存」这类叠字。
    - 更长 token 优先：要给「方」加偏置时，先看「方形/方案/方向」这些以「方」
      开头的 token 是否本来就更高分，高就不加。否则「方形桌子」被压成「方型」。
    - 每个词只加一次（提示词里那次不算）：坏音频（合成语音坏掉的样本）上持续
      加偏置会一路复读「会话会话会话…」到 token 上限，实测 CER 直接冲出 800%。
    """
    import mlx.core as mx
    from mlx_audio.lm.sample_utils import make_sampler
    from mlx_audio.stt.utils import load_model

    with contextlib.redirect_stdout(sys.stderr):
        model = load_model(_model)
    tokenizer = model._tokenizer
    sampler = make_sampler(0.0)
    HOTWORD_BIAS = 8.0

    # 词表文本整份解一次（15 万条约 0.3 秒），取出「以热词 token 开头」的候选就扔，
    # 不留常驻副本（全存要几十 MB，这台 8G 机器没必要）。
    def _extensions(base_texts):
        ids = sorted({int(i) for i in tokenizer.get_vocab().values()})
        found = {i: [] for i in base_texts}
        for j, text in zip(ids, tokenizer.decode([[i] for i in ids])):
            if not text or len(text) > 6:
                continue
            for i, base in base_texts.items():
                if j != i and text.startswith(base):
                    found[i].append(j)
        return found

    def _processor(words):
        ids = sorted({int(i) for word in words for i in tokenizer.encode(word)})
        base_texts = {i: tokenizer.decode([i]) for i in ids}
        found = _extensions(base_texts)
        rows = []
        for i in ids:
            # 没有更长的候选时补自己：自己的分数不会高于自己，等价于不设这道关。
            rows.append(found[i] or [i])
        width = max(len(row) for row in rows)
        ext = mx.array([row + [row[-1]] * (width - len(row)) for row in rows],
                       dtype=mx.int32)
        want = mx.array(ids, dtype=mx.int32)
        # 第一次调用看到的就是整段提示词（提示词里本来就有热词），拿它当基线扣掉。
        baseline = {}

        def apply(tokens, logits):
            row = logits.reshape(-1, logits.shape[-1])[-1]
            hist = {}
            for token in tokens.tolist():
                token = int(token)
                hist[token] = hist.get(token, 0) + 1
            if not baseline:
                baseline.update({i: hist.get(i, 0) for i in ids})
            scores = mx.stack([mx.take(row, want), mx.max(mx.take(row, ext), axis=1)],
                              axis=1).tolist()
            allowed = [i for k, i in enumerate(ids)
                       if hist.get(i, 0) <= baseline[i] and not scores[k][1] > scores[k][0]]
            if allowed:
                logits[..., allowed] = logits[..., allowed] + HOTWORD_BIAS
            return logits

        return apply

    # 只留当前这份热词的处理器：换词后首句重建（词表已缓存，剩几十毫秒）。
    cached = {}

    def transcribe(wav, hotwords):
        prompt = None
        processors = None
        if hotwords:
            prompt = ('请结合上下文信息，更加准确地完成语音转写任务。'
                      '下面是常见专有名词的固定写法，发音相同也按这个写法：[%s]'
                      % ', '.join(hotwords))
            key = tuple(hotwords)
            processor = cached.get(key)
            if processor is None:
                processor = cached[key] = _processor(hotwords)
            processors = [processor]
        tokens = []
        with contextlib.redirect_stdout(sys.stderr):
            for token, _ in model.stream_generate(
                    str(wav), sampler=sampler, logits_processors=processors,
                    language='Chinese', system_prompt=prompt):
                tokens.append(int(token))
        _, text = model.extract_language(tokenizer.decode(tokens, skip_special_tokens=True))
        return text.strip()

    def prefix_for(hotwords):
        if hotwords:
            # 没有 KV 可建，但把处理器先建好：词表要解一遍 15 万条（约 0.5 秒），
            # 放在预热里做，用户改完热词再说话就不用等这一步。
            key = tuple(hotwords)
            if cached.get(key) is None:
                cached[key] = _processor(hotwords)
        return None

    return transcribe, prefix_for


transcribe, prefix_for = _qwen3()
print(json.dumps({'ready': True}), flush=True)


def run(wav, hotwords):
    elapsed = voiced_ms(wav)
    if elapsed is not None and elapsed < MIN_VOICED_MS:
        # 没说话：直接给空，别把噪声送进模型顺着热词编一大串
        return ''
    return transcribe(wav, hotwords)


for line in sys.stdin:
    line = line.strip()
    if not line:
        continue
    try:
        request = json.loads(line)
        if request.get('prewarm'):
            # 热词刚改完：只重建前缀，不出文字
            with contextlib.redirect_stdout(sys.stderr):
                prefix_for(request.get('hotwords') or None)
            print(json.dumps({'ok': True}), flush=True)
            continue
        # 库会往 stdout 打进度，协议行只占 stdout，其余借给 stderr
        with contextlib.redirect_stdout(sys.stderr):
            text = run(request['wav'], request.get('hotwords') or None)
        print(json.dumps({'ok': True, 'text': text}, ensure_ascii=False), flush=True)
    except Exception as exc:  # noqa: BLE001 — 一句话失败不能把常驻进程带走
        print(json.dumps({'ok': False, 'error': str(exc)[-300:]}, ensure_ascii=False),
              flush=True)

