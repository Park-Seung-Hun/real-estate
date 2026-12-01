import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { ApiError, createListing, getComplex, isNoHousehold, isUnauthenticated } from '../api/client'
import type { ComplexDetail, PriceSource } from '../api/client'
import { formatArea } from '../format'

type Handlers = { snapshot: () => () => boolean; onNoHousehold: () => void; onUnauthenticated: () => void }

const RETRY = '잠시 후 다시 시도해 주세요.'
const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'
const CUSTOM = 'custom'
const SOURCES: PriceSource[] = ['네이버 부동산', '호갱노노', 'KB부동산', '직방', '중개사무소', '기타']

// 서버의 detail과 같은 문구(research R8). 화면은 서버에서 pointer만 읽는다.
const MESSAGES = {
  dong: '동은 1자 이상 20자 이하로 입력해 주세요.',
  ho: '호는 20자 이하로 입력해 주세요.',
  exclusiveArea: '전용면적은 1.00부터 999.99까지 입력해 주세요.',
  address: '주소는 1자 이상 100자 이하로 입력해 주세요.',
  visitAt: '방문 일시를 날짜와 시각으로 입력해 주세요.',
  askingPrice: '호가는 1만원부터 9,999,999만원까지 정수로 입력해 주세요.',
  priceSource: '호가 출처를 목록에서 골라 주세요.',
  checkedOn: '호가 확인 날짜는 오늘이나 그 이전 날짜로 입력해 주세요.',
}
type Field = keyof typeof MESSAGES
const FIELDS = Object.keys(MESSAGES) as Field[]
type Errors = Partial<Record<Field, string>>

// 모두 입력란의 글자 그대로다. area는 전용면적 목록의 값, customArea는 직접 입력이다.
type Values = {
  dong: string
  ho: string
  area: string
  customArea: string
  askingPrice: string
  priceSource: string
  checkedOn: string
  address: string
  visitAt: string
}

// 휴대폰의 시간대와 관계없이 Asia/Seoul 날짜(YYYY-MM-DD)
const seoulToday = () =>
  new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' })
    .format(new Date())
    .replace(/^(\d+)\/(\d+)\/(\d+)$/, '$3-$1-$2')

const length = (text: string) => [...text.trim()].length

// 부동소수점 오차가 없게 1/10000 단위의 정수로 판정한다. 둘째 자리 반올림 값이 1.00~999.99인 범위는 0.9950 이상 999.9950 미만이다.
const validArea = (text: string) => {
  const match = /^(\d+)(?:\.(\d+))?$/.exec(text)
  if (!match) return false
  const fraction = (match[2] ?? '').replace(/0+$/, '')
  if (fraction.length > 4) return false
  const scaled = Number(match[1] + fraction.padEnd(4, '0'))
  return scaled >= 9950 && scaled < 9999950
}

const areaText = (values: Values) => (values.area === CUSTOM ? values.customArea : values.area)

function validate(values: Values, badVisitAt: boolean): Errors {
  const { dong, ho, askingPrice, priceSource, checkedOn, address, visitAt } = values
  const valid: Record<Field, boolean> = {
    dong: length(dong) >= 1 && length(dong) <= 20,
    ho: length(ho) <= 20,
    exclusiveArea: validArea(areaText(values)),
    address: length(address) >= 1 && length(address) <= 100,
    // 일부만 입력하면 값이 빈 글자라 badInput으로만 알 수 있다.
    visitAt: !badVisitAt && (visitAt === '' || /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(visitAt)),
    askingPrice: /^\d+$/.test(askingPrice) && Number(askingPrice) >= 1 && Number(askingPrice) <= 9999999,
    priceSource: priceSource !== '',
    // 연도가 네 자리를 넘으면 글자 비교가 날짜 순서와 달라지므로 길이를 먼저 본다.
    checkedOn: checkedOn.length === 10 && checkedOn <= seoulToday(),
  }
  return Object.fromEntries(FIELDS.filter((field) => !valid[field]).map((field) => [field, MESSAGES[field]]))
}

// 단지가 바뀌면 부르는 쪽이 key를 바꿔 새로 마운트한다.
export function ListingFormPage({
  complexId,
  snapshot,
  onNoHousehold,
  onUnauthenticated,
}: { complexId: number } & Handlers) {
  const navigate = useNavigate()
  const [detail, setDetail] = useState<ComplexDetail | null>(null)
  const [values, setValues] = useState<Values | null>(null)
  const [errors, setErrors] = useState<Errors>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const mounted = useRef(true)
  const sending = useRef(false)
  const visitAtInput = useRef<HTMLInputElement>(null)

  // 401과 403 NO_HOUSEHOLD는 화면을 떠난 뒤에 와도 같은 로그인 세션이면 처리한다. show는 화면이 남아 있을 때만 부른다(research R11).
  const onError = (same: () => boolean, error: unknown, show: () => void) => {
    if (isUnauthenticated(error)) {
      if (same()) onUnauthenticated()
      return
    }
    if (isNoHousehold(error) && same()) onNoHousehold()
    if (mounted.current) show()
  }

  useEffect(() => {
    mounted.current = true
    const same = snapshot()
    getComplex(complexId).then(
      (next) => {
        if (!mounted.current) return
        // 관심 단지가 아니면 등록 화면을 방문 기록에 남기지 않고 단지 상세로 간다.
        if (!next.interest) {
          navigate(`/complexes/${complexId}`, { replace: true })
          return
        }
        setDetail(next)
        setValues({
          dong: '',
          ho: '',
          area: next.areas.length > 0 ? String(next.areas[0]) : CUSTOM,
          customArea: '',
          askingPrice: '',
          priceSource: '',
          checkedOn: seoulToday(),
          address: next.address,
          visitAt: '',
        })
      },
      (error) => onError(same, error, () => setFailure(RETRY)),
    )
    return () => {
      mounted.current = false
    }
  }, [])

  const submit = (event: FormEvent, current: Values) => {
    event.preventDefault()
    if (sending.current) return
    setFailure(null)
    const invalid = validate(current, visitAtInput.current?.validity.badInput ?? false)
    setErrors(invalid)
    if (Object.keys(invalid).length > 0) return
    sending.current = true
    setSaving(true)
    const same = snapshot()
    createListing({
      complexId,
      dong: current.dong.trim(),
      ho: current.ho.trim() || null,
      exclusiveArea: Number(areaText(current)),
      address: current.address.trim(),
      visitAt: current.visitAt || null,
      askingPrice: Number(current.askingPrice),
      priceSource: current.priceSource as PriceSource,
      checkedOn: current.checkedOn,
    }).then(
      ({ listingId }) => {
        if (mounted.current) navigate(`/complexes/${complexId}/listings/${listingId}`, { replace: true })
      },
      (error) => {
        sending.current = false
        onError(same, error, () => {
          setSaving(false)
          if (!(error instanceof ApiError) || error.status !== 400) {
            setFailure(SAVE_FAILED)
            return
          }
          const field = FIELDS.find((name) => error.pointer === `#/${name}`)
          if (field) setErrors({ [field]: MESSAGES[field] })
          else setFailure(RETRY)
        })
      },
    )
  }

  const form = () => {
    if (!detail || !values) return null
    const control = (key: keyof Values, field?: Field) => ({
      id: key,
      className: 'input',
      value: values[key],
      onChange: (e: { target: { value: string } }) => {
        const { value } = e.target
        setValues((previous) => previous && { ...previous, [key]: value })
      },
      'aria-invalid': field && errors[field] ? true : undefined,
      'aria-describedby': field && errors[field] ? `${field}-error` : undefined,
    })
    const message = (field: Field) => errors[field] && <p id={`${field}-error`}>{errors[field]}</p>

    return (
      <>
        <h1>매물 등록</h1>
        <p>{detail.name}</p>
        <form noValidate onSubmit={(e) => submit(e, values)}>
          <label htmlFor="dong">동</label>
          <input {...control('dong', 'dong')} type="text" placeholder="예: 101동" />
          {message('dong')}
          <label htmlFor="ho">호</label>
          <input {...control('ho', 'ho')} type="text" placeholder="예: 1203호" />
          {message('ho')}
          <label htmlFor="area">전용면적</label>
          <select {...control('area', values.area === CUSTOM ? undefined : 'exclusiveArea')} className="select">
            {detail.areas.map((a) => (
              <option key={a} value={String(a)}>
                {formatArea(a)}
              </option>
            ))}
            <option value={CUSTOM}>직접 입력</option>
          </select>
          {values.area === CUSTOM && (
            <>
              <label htmlFor="customArea">직접 입력</label>
              <input {...control('customArea', 'exclusiveArea')} type="text" inputMode="decimal" />
            </>
          )}
          {message('exclusiveArea')}
          <label htmlFor="askingPrice">호가(만원)</label>
          <input {...control('askingPrice', 'askingPrice')} type="text" inputMode="numeric" />
          {message('askingPrice')}
          <label htmlFor="priceSource">호가 출처</label>
          <select {...control('priceSource', 'priceSource')} className="select">
            <option value="" />
            {SOURCES.map((source) => (
              <option key={source} value={source}>
                {source === '중개사무소' ? '중개사무소(방문이나 전화)' : source}
              </option>
            ))}
          </select>
          {message('priceSource')}
          <label htmlFor="checkedOn">호가 확인 날짜</label>
          <input {...control('checkedOn', 'checkedOn')} type="date" />
          {message('checkedOn')}
          <label htmlFor="address">주소</label>
          <input {...control('address', 'address')} type="text" />
          {message('address')}
          <label htmlFor="visitAt">방문 일시</label>
          <input {...control('visitAt', 'visitAt')} ref={visitAtInput} type="datetime-local" />
          {message('visitAt')}
          <button className="button" type="submit" disabled={saving}>
            매물 등록
          </button>
        </form>
      </>
    )
  }

  return (
    <>
      <button className="button" type="button" onClick={() => navigate(`/complexes/${complexId}`)}>
        {'<'}
      </button>
      {form()}
      {failure && <p>{failure}</p>}
    </>
  )
}
