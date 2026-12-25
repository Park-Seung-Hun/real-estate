import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { useLocation, useNavigate } from 'react-router'
import {
  ApiError,
  createListing,
  deleteListing,
  getComplex,
  getListing,
  isListingModified,
  locateAddress,
  updateListing,
} from '../api/client'
import type { ComplexDetail, Listing, PriceSource } from '../api/client'
import { formatArea } from '../format'
import { LocationMap } from './LocationMap'
import { useListingErrors } from './useListingErrors'
import type { Handlers } from './useListingErrors'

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

// 서버의 Strings.strip과 같은 글자를 지운다(자바스크립트 공백에는 U+001C~U+001F가 없다).
const strip = (text: string) => text.replace(/^[\s\u001c-\u001f]+|[\s\u001c-\u001f]+$/g, '')
const length = (text: string) => [...strip(text)].length
const validAddress = (text: string) => length(text) >= 1 && length(text) <= 100
// 지도를 요청할 주소. 저장할 수 없는 주소면 null이다.
const mapped = (text: string) => (validAddress(text) ? strip(text) : null)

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
    address: validAddress(address),
    // 일부만 입력하면 값이 빈 글자라 badInput으로만 알 수 있다.
    visitAt: !badVisitAt && (visitAt === '' || /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(visitAt)),
    askingPrice: /^\d+$/.test(askingPrice) && Number(askingPrice) >= 1 && Number(askingPrice) <= 9999999,
    priceSource: priceSource !== '',
    // 연도가 네 자리를 넘으면 글자 비교가 날짜 순서와 달라지므로 길이를 먼저 본다.
    checkedOn: checkedOn.length === 10 && checkedOn <= seoulToday(),
  }
  return Object.fromEntries(FIELDS.filter((field) => !valid[field]).map((field) => [field, MESSAGES[field]]))
}

// 수정 모드에서 저장된 값. 호가 셋은 수정하지 않아 비워 둔다.
const savedValues = (listing: Listing, areas: number[]): Values => {
  const listed = areas.includes(listing.exclusiveArea)
  return {
    dong: listing.dong,
    ho: listing.ho ?? '',
    area: listed ? String(listing.exclusiveArea) : CUSTOM,
    customArea: listed ? '' : String(listing.exclusiveArea),
    askingPrice: '',
    priceSource: '',
    checkedOn: '',
    address: listing.address,
    visitAt: listing.visitAt ?? '',
  }
}

const PRICE_FIELDS: Field[] = ['askingPrice', 'priceSource', 'checkedOn']

// 단지나 매물이 바뀌면 부르는 쪽이 key를 바꿔 새로 마운트한다. listingId가 있으면 수정 모드다.
export function ListingFormPage({
  complexId,
  listingId,
  ...handlers
}: { complexId: number; listingId?: number } & Handlers) {
  const navigate = useNavigate()
  const { state } = useLocation()
  const editing = listingId !== undefined
  const detailPath = `/complexes/${complexId}/listings/${listingId}`
  const [detail, setDetail] = useState<ComplexDetail | null>(null)
  const [values, setValues] = useState<Values | null>(null)
  const [errors, setErrors] = useState<Errors>({})
  // 지금 지도에 쓰는 주소
  const [mapAddress, setMapAddress] = useState<string | null>(null)
  const [failure, setFailure] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  // 수정 모드에서 읽은 version, 동시 수정 충돌, 삭제 확인 창
  const [version, setVersion] = useState(0)
  const [conflict, setConflict] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const { gone, mounted, onError, onListingError } = useListingErrors(complexId, handlers)
  const sending = useRef(false)
  const visitAtInput = useRef<HTMLInputElement>(null)

  // 단지를 읽어 입력란을 채운다. saved가 있으면 수정 모드다.
  const fill = (id: number, saved?: Listing) => {
    const same = handlers.snapshot()
    getComplex(id).then(
      (next) => {
        if (!mounted.current) return
        // 관심 단지가 아니면 입력 화면을 방문 기록에 남기지 않고 단지 상세로 간다.
        if (!next.interest) {
          navigate(`/complexes/${id}`, { replace: true })
          return
        }
        setDetail(next)
        setMapAddress(mapped(saved ? saved.address : next.address))
        setValues(
          saved
            ? savedValues(saved, next.areas)
            : {
                dong: '',
                ho: '',
                area: next.areas.length > 0 ? String(next.areas[0]) : CUSTOM,
                customArea: '',
                askingPrice: '',
                priceSource: '',
                checkedOn: seoulToday(),
                address: next.address,
                visitAt: '',
              },
        )
        if (!saved) return
        setVersion(saved.version)
        setErrors({})
        setFailure(null)
        setConflict(false)
        sending.current = false
        setSaving(false)
      },
      (error) => onError(same, error, () => loadFailed()),
    )
  }

  const loadFailed = () => {
    sending.current = false
    setSaving(false)
    setFailure(RETRY)
  }

  const load = () => {
    if (listingId === undefined) {
      fill(complexId)
      return
    }
    const same = handlers.snapshot()
    getListing(listingId).then(
      (listing) => {
        if (!mounted.current) return
        // 주소의 단지 번호가 매물의 단지와 다르면 주소를 바꾼다.
        if (listing.complexId !== complexId) {
          navigate(`/complexes/${listing.complexId}/listings/${listingId}/edit`, { replace: true, state })
          return
        }
        fill(listing.complexId, listing)
      },
      (error) => onListingError(same, error, loadFailed),
    )
  }

  useEffect(load, [])

  const reload = () => {
    if (sending.current) return
    sending.current = true
    setSaving(true)
    setFailure(null)
    load()
  }

  // 저장과 삭제는 응답 전에 한 번만 보낸다.
  const send = <T,>(request: () => Promise<T>, done: (result: T) => void, failed: (error: unknown) => void) => {
    sending.current = true
    setSaving(true)
    const same = handlers.snapshot()
    request().then(
      (result) => {
        if (mounted.current) done(result)
      },
      (error) => {
        sending.current = false
        const report = editing ? onListingError : onError
        report(same, error, () => {
          setSaving(false)
          failed(error)
        })
      },
    )
  }

  const saveFailed = (error: unknown) => {
    if (isListingModified(error)) {
      setConflict(true)
      return
    }
    if (!(error instanceof ApiError) || error.status !== 400) {
      setFailure(SAVE_FAILED)
      return
    }
    const field = FIELDS.find((name) => error.pointer === `#/${name}`)
    if (field) setErrors({ [field]: MESSAGES[field] })
    else setFailure(RETRY)
  }

  const submit = (event: FormEvent, current: Values) => {
    event.preventDefault()
    if (sending.current) return
    setFailure(null)
    const invalid = validate(current, visitAtInput.current?.validity.badInput ?? false)
    if (editing) PRICE_FIELDS.forEach((field) => delete invalid[field])
    setErrors(invalid)
    if (Object.keys(invalid).length > 0) return
    const input = {
      dong: strip(current.dong),
      ho: strip(current.ho) || null,
      exclusiveArea: Number(areaText(current)),
      address: strip(current.address),
      visitAt: current.visitAt || null,
    }
    if (listingId !== undefined) {
      send(
        () => updateListing(listingId, { ...input, version }),
        // 매물 상세에서 열었으면 기록의 매물 상세로 돌아간다(research R11).
        () => (state?.fromDetail ? navigate(-1) : navigate(detailPath, { replace: true })),
        saveFailed,
      )
      return
    }
    send(
      () =>
        createListing({
          complexId,
          ...input,
          askingPrice: Number(current.askingPrice),
          priceSource: current.priceSource as PriceSource,
          checkedOn: current.checkedOn,
        }),
      (created) => navigate(`/complexes/${complexId}/listings/${created.listingId}`, { replace: true }),
      saveFailed,
    )
  }

  const remove = (id: number) => {
    if (sending.current) return
    setFailure(null)
    send(
      () => deleteListing(id),
      () => navigate(`/complexes/${complexId}`, { replace: true }),
      () => {
        setConfirming(false)
        setFailure(RETRY)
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
        <h1>{editing ? '매물 수정' : '매물 등록'}</h1>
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
          {!editing && (
            <>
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
            </>
          )}
          <label htmlFor="address">주소</label>
          <input
            {...control('address', 'address')}
            type="text"
            onChange={(e) => {
              control('address').onChange(e)
              setMapAddress(null)
            }}
            onBlur={(e) => setMapAddress(mapped(e.target.value))}
          />
          {message('address')}
          <LocationMap address={mapAddress} locate={locateAddress} snapshot={handlers.snapshot} onError={onError} />
          <label htmlFor="visitAt">방문 일시</label>
          <input {...control('visitAt', 'visitAt')} ref={visitAtInput} type="datetime-local" />
          {message('visitAt')}
          <button className="button" type="submit" disabled={saving}>
            {editing ? '매물 저장' : '매물 등록'}
          </button>
        </form>
        {conflict && (
          <>
            <p>다른 구성원이 먼저 고쳤습니다. 다시 불러온 뒤 고치세요.</p>
            <button className="button" type="button" disabled={saving} onClick={reload}>
              다시 불러오기
            </button>
          </>
        )}
        {editing && (
          <button className="button" type="button" disabled={saving} onClick={() => setConfirming(true)}>
            매물 삭제
          </button>
        )}
        {editing && confirming && (
          <div className="sheet-backdrop">
            <div className="sheet" role="dialog" aria-modal="true" aria-label="매물 삭제">
              <p>매물과 호가 기록이 삭제되고 되돌릴 수 없습니다.</p>
              <button className="button" type="button" disabled={saving} onClick={() => remove(listingId)}>
                삭제
              </button>
              {/* 보낸 삭제는 되돌릴 수 없어 응답 전에는 취소도 막는다 */}
              <button className="button" type="button" disabled={saving} onClick={() => setConfirming(false)}>
                취소
              </button>
            </div>
          </div>
        )}
      </>
    )
  }

  return (
    <>
      <button
        className="button"
        type="button"
        onClick={() => navigate(editing ? detailPath : `/complexes/${complexId}`)}
      >
        {'<'}
      </button>
      {gone ? (
        <p>이미 삭제된 매물입니다.</p>
      ) : (
        <>
          {form()}
          {failure && <p>{failure}</p>}
        </>
      )}
    </>
  )
}
