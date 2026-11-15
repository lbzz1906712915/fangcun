/**
 * 设置里的一行滑块：左边名字（可带一行小注），右边当前值。
 * 外观全部走 App.css 里的 .设置项 / .滑杆 / .滑杆值，不自带颜色与尺寸。
 */
type 参数 = {
  名: string;
  注?: string;
  值: number;
  最小: number;
  最大: number;
  /** 值后面的单位，如 px；省略就只显示数字 */
  单位?: string;
  onChange: (值: number) => void;
};

export default function 滑杆({ 名, 注, 值, 最小, 最大, 单位 = "", onChange }: 参数) {
  return (
    <div className="设置项">
      <div className="设置名">
        {名}
        {注 && <span className="设置注">{注}</span>}
      </div>
      <div className="滑杆">
        <input
          type="range"
          min={最小}
          max={最大}
          step={1}
          value={值}
          onChange={(e) => onChange(Number(e.target.value))}
          aria-label={名}
        />
        <span className="滑杆值">
          {值}
          {单位}
        </span>
      </div>
    </div>
  );
}
