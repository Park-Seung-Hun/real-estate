import type { Trend } from '../api/client'
import { formatAmount, formatArea } from '../format'

// viewBox 320x160 안에서 점을 그리는 영역
const LEFT = 60
const RIGHT = 312
const TOP = 12
const BOTTOM = 132

const month = (date: string) => Number(date.slice(0, 4)) * 12 + Number(date.slice(5, 7))

export function TradeTrend({ area, trend }: { area: number; trend: Trend | 'failed' | null }) {
  return (
    <>
      <div className="trend">
        {trend === 'failed' ? (
          <p>잠시 후 다시 시도해 주세요.</p>
        ) : (
          trend &&
          (trend.items.length === 0 ? <p>추이에 표시할 거래가 없습니다.</p> : <Chart area={area} trend={trend} />)
        )}
      </div>
      <p>가로축 계약월, 세로축 거래 금액</p>
      <p>해제된 거래는 제외했습니다.</p>
    </>
  )
}

function Chart({ area, trend: { from, to, items } }: { area: number; trend: Trend }) {
  const amounts = items.map((item) => item.amount)
  const low = Math.min(...amounts)
  const high = Math.max(...amounts)
  const count = items.reduce((sum, item) => sum + item.sameKeyCount, 0)
  const x = (date: string) => LEFT + ((month(date) - month(from)) / (month(to) - month(from))) * (RIGHT - LEFT)
  const y = (amount: number) =>
    high === low ? (TOP + BOTTOM) / 2 : BOTTOM - ((amount - low) / (high - low)) * (BOTTOM - TOP)
  const label =
    `${formatArea(area)} 실거래 추이. 거래 ${count}건, ` +
    `가장 낮은 금액 ${formatAmount(low)}, 가장 높은 금액 ${formatAmount(high)}`
  return (
    <svg role="img" aria-label={label} viewBox="0 0 320 160">
      <text x={LEFT - 4} y={y(high) + 4} textAnchor="end">
        {formatAmount(high)}
      </text>
      {high !== low && (
        <text x={LEFT - 4} y={y(low) + 4} textAnchor="end">
          {formatAmount(low)}
        </text>
      )}
      <text x={LEFT} y={150}>
        {from.slice(0, 7)}
      </text>
      <text x={RIGHT} y={150} textAnchor="end">
        {to.slice(0, 7)}
      </text>
      {items.map((item, i) => (
        <circle key={i} className="trend-point" cx={x(item.dealDate)} cy={y(item.amount)} r={3} />
      ))}
    </svg>
  )
}
