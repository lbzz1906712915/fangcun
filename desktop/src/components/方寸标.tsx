/**
 * 方寸标记：只画手机端 App 图标里面的那几笔——白描边引号「」加中间两个渐变点和一根光标，
 * 不画那块近黑底。括号走 currentColor，暗色主题下发白、浅色主题下发黑。
 */
export default function 方寸标({
  size = 22,
  className,
}: {
  size?: number;
  className?: string;
}) {
  // 图形本身占 1024 画布中间约 526×446，裁掉留白，缩到 size 宽时线条才有分量
  return (
    <svg
      className={className}
      width={size}
      height={Math.round((size * 446) / 526)}
      viewBox="250 270 526 446"
      fill="none"
      aria-hidden="true"
    >
      <defs>
        <linearGradient id="fc-grad" gradientUnits="userSpaceOnUse" x1="380" y1="430" x2="620" y2="550">
          <stop offset="0" stopColor="#7FDBFF" />
          <stop offset="0.55" stopColor="#5AA8FF" />
          <stop offset="1" stopColor="#8A6BFF" />
        </linearGradient>
      </defs>
      <path
        d="M430,300 H370 A90,90 0 0 0 280,390 V594 A90,90 0 0 0 370,684 H430"
        stroke="currentColor"
        strokeWidth="44"
        strokeLinecap="round"
      />
      <path
        d="M594,300 H654 A90,90 0 0 1 744,390 V594 A90,90 0 0 1 654,684 H594"
        stroke="currentColor"
        strokeWidth="44"
        strokeLinecap="round"
      />
      <circle cx="432" cy="492" r="30" fill="url(#fc-grad)" />
      <circle cx="512" cy="492" r="30" fill="url(#fc-grad)" />
      <rect x="578" y="442" width="26" height="100" rx="13" fill="url(#fc-grad)" />
    </svg>
  );
}
