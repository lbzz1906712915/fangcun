// 方寸桌面端壳：窗口、菜单，其余全在前端。

use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::{Emitter, Manager};

#[tauri::command]
fn greet(name: &str) -> String {
    format!("Hello, {}! You've been greeted from Rust!", name)
}

/// 保存代码面板里改过的文件。
/// 不走 8888 的 /api/v1/files/write：那条 POST 强制要 X-Android-ID 头，
/// 而 WebView 带自定义头会先发跨站预检，预检只放行 Content-Type / X-Request-Id，
/// 结果整条保存链路在桌面端必然被拒。桌面端本来就在同一台机器上，直接落盘。
#[tauri::command]
fn write_text_file(path: String, content: String) -> Result<(), String> {
    let p = std::path::Path::new(&path);
    match std::fs::metadata(p) {
        Ok(m) if m.is_file() => {}
        Ok(_) => return Err(format!("{path} 不是文件，拒绝覆盖")),
        Err(_) => return Err(format!("{path} 不存在")),
    }
    std::fs::write(p, content.as_bytes()).map_err(|e| format!("写入失败：{e}"))
}

/// 前端启动诊断：打包版没有 devtools，把异常追加到 ~/AI/.tmp/fangcun-diag.log。
#[tauri::command]
fn diag(msg: String) {
    use std::io::Write;
    let Some(home) = std::env::var_os("HOME") else {
        return;
    };
    let dir = std::path::Path::new(&home).join("AI/.tmp");
    let _ = std::fs::create_dir_all(&dir);
    if let Ok(mut f) = std::fs::OpenOptions::new()
        .create(true)
        .append(true)
        .open(dir.join("fangcun-diag.log"))
    {
        let _ = writeln!(f, "{msg}");
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_http::init())
        .setup(|app| {
            // 开窗位置：屏幕宽度 1/4 处起，竖直居中。系统默认居中会压住屏幕正中，
            // 用户要求往左放；这里只在启动时摆一次，之后用户拖到哪就留哪。
            if let Some(窗) = app.get_webview_window("main") {
                if let Ok(Some(屏)) = 窗.current_monitor() {
                    let 屏宽 = 屏.size().width as f64;
                    let 屏高 = 屏.size().height as f64;
                    let 高 = 窗.outer_size().map(|s| s.height as f64).unwrap_or(0.0);
                    let x = (屏宽 * 0.25).round() as i32;
                    let y = ((屏高 - 高) / 2.0).round().max(0.0) as i32;
                    let _ = 窗.set_position(tauri::PhysicalPosition::new(x, y));
                }
            }

            // 用系统默认菜单做底（保留复制粘贴、窗口、退出这些标准项），
            // 再把「设置…」插进 macOS 的应用菜单：方寸 → 设置…，Cmd+,
            let 菜单 = Menu::default(app.handle())?;

            #[cfg(target_os = "macos")]
            {
                use tauri::menu::MenuItemKind;
                if let Some(MenuItemKind::Submenu(应用菜单)) = 菜单.items()?.into_iter().next() {
                    let 设置 = MenuItem::with_id(app, "settings", "设置…", true, Some("CmdOrCtrl+,"))?;
                    应用菜单.prepend(&设置)?;
                    应用菜单.insert(&PredefinedMenuItem::separator(app)?, 1)?;
                }
            }

            // Windows / Linux 不往菜单栏塞：那边入口是窗口右上角的齿轮（同一个设置面板）
            app.set_menu(菜单)?;
            Ok(())
        })
        .on_menu_event(|app, event| {
            if event.id() == "settings" {
                let _ = app.emit("fangcun-settings", ());
            }
        })
        .invoke_handler(tauri::generate_handler![greet, write_text_file, diag])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}
