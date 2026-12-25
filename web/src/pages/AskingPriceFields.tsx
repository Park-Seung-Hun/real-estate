import type { PriceSource } from '../api/client'

// 모두 입력란의 글자 그대로다.
export type PriceValues = { askingPrice: string; priceSource: string; checkedOn: string }
export type PriceField = keyof PriceValues
export type PriceErrors = Partial<Record<PriceField, string>>

const SOURCES: PriceSource[] = ['네이버 부동산', '호갱노노', 'KB부동산', '직방', '중개사무소', '기타']

// 서버의 detail과 같은 문구(004 research R8). 화면은 서버에서 pointer만 읽는다.
export const PRICE_MESSAGES: Record<PriceField, string> = {
  askingPrice: '호가는 1만원부터 9,999,999만원까지 정수로 입력해 주세요.',
  priceSource: '호가 출처를 목록에서 골라 주세요.',
  checkedOn: '호가 확인 날짜는 오늘이나 그 이전 날짜로 입력해 주세요.',
}

// 휴대폰의 시간대와 관계없이 Asia/Seoul 날짜(YYYY-MM-DD)
export const seoulToday = () =>
  new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' })
    .format(new Date())
    .replace(/^(\d+)\/(\d+)\/(\d+)$/, '$3-$1-$2')

export const validatePrice = ({ askingPrice, priceSource, checkedOn }: PriceValues): PriceErrors => {
  const errors: PriceErrors = {}
  if (!/^\d+$/.test(askingPrice) || Number(askingPrice) < 1 || Number(askingPrice) > 9999999) {
    errors.askingPrice = PRICE_MESSAGES.askingPrice
  }
  if (priceSource === '') errors.priceSource = PRICE_MESSAGES.priceSource
  // 연도가 네 자리를 넘으면 글자 비교가 날짜 순서와 달라지므로 길이를 먼저 본다.
  if (checkedOn.length !== 10 || checkedOn > seoulToday()) errors.checkedOn = PRICE_MESSAGES.checkedOn
  return errors
}

export function AskingPriceFields({
  values,
  errors,
  onChange,
}: {
  values: PriceValues
  errors: PriceErrors
  onChange: (field: PriceField, value: string) => void
}) {
  const control = (field: PriceField) => ({
    id: field,
    className: 'input',
    value: values[field],
    onChange: (e: { target: { value: string } }) => onChange(field, e.target.value),
    'aria-invalid': errors[field] ? true : undefined,
    'aria-describedby': errors[field] ? `${field}-error` : undefined,
  })
  const message = (field: PriceField) => errors[field] && <p id={`${field}-error`}>{errors[field]}</p>

  return (
    <>
      <label htmlFor="askingPrice">호가(만원)</label>
      <input {...control('askingPrice')} type="text" inputMode="numeric" />
      {message('askingPrice')}
      <label htmlFor="priceSource">호가 출처</label>
      <select {...control('priceSource')} className="select">
        <option value="" />
        {SOURCES.map((source) => (
          <option key={source} value={source}>
            {source === '중개사무소' ? '중개사무소(방문이나 전화)' : source}
          </option>
        ))}
      </select>
      {message('priceSource')}
      <label htmlFor="checkedOn">호가 확인 날짜</label>
      <input {...control('checkedOn')} type="date" />
      {message('checkedOn')}
    </>
  )
}
