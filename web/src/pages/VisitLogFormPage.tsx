import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { useLocation, useNavigate } from 'react-router'
import { ApiError, createVisitLog, getChecklist, getListing, isVisitLogExists } from '../api/client'
import type { Checklist, Listing } from '../api/client'
import { seoulToday, storable, strip, textLength } from '../format'
import { useListingErrors } from './useListingErrors'
import type { Handlers } from './useListingErrors'

const RETRY = '잠시 후 다시 시도해 주세요.'
const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'
const EXISTS = '같은 방문일의 내 기록이 이미 있습니다. 그 기록을 수정하세요.'

const MESSAGES = {
  visitedOn: '방문일은 오늘이나 그 이전 날짜로 입력해 주세요.',
  memo: '메모는 2,000자 이하로 입력해 주세요.',
  score: '점수는 1에서 5 사이여야 합니다.',
}
type Field = keyof typeof MESSAGES
const FIELDS = Object.keys(MESSAGES) as Field[]

// 매물이 바뀌면 부르는 쪽이 key를 바꿔 새로 마운트한다.
export function VisitLogFormPage({
  complexId,
  listingId,
  myName,
  ...handlers
}: { complexId: number; listingId: number; myName: string | null } & Handlers) {
  const navigate = useNavigate()
  const { state } = useLocation()
  const detailPath = `/complexes/${complexId}/listings/${listingId}`
  const [listing, setListing] = useState<Listing | null>(null)
  const [checklist, setChecklist] = useState<Checklist | null>(null)
  const [visitedOn, setVisitedOn] = useState(seoulToday)
  const [checked, setChecked] = useState<ReadonlySet<number>>(new Set())
  const [memo, setMemo] = useState('')
  const [score, setScore] = useState('')
  const [errors, setErrors] = useState<Partial<Record<Field, string>>>({})
  const [failure, setFailure] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const sending = useRef(false)
  const { gone, mounted, onError, onListingError } = useListingErrors(complexId, handlers)

  useEffect(() => {
    const same = handlers.snapshot()
    const loadFailed = () => setFailure(RETRY)
    getListing(listingId).then(
      (next) => {
        if (!mounted.current) return
        // 주소의 단지 번호가 매물의 단지와 다르면 주소를 바꾼다.
        if (next.complexId !== complexId)
          navigate(`/complexes/${next.complexId}/listings/${listingId}/visit-logs/new`, { replace: true, state })
        else setListing(next)
      },
      (error) => onListingError(same, error, loadFailed),
    )
    getChecklist().then(
      (next) => mounted.current && setChecklist(next),
      (error) => onError(same, error, loadFailed),
    )
  }, [])

  const toggle = (id: number) =>
    setChecked((previous) => {
      const next = new Set(previous)
      if (!next.delete(id)) next.add(id)
      return next
    })

  const saveFailed = (error: unknown) => {
    if (isVisitLogExists(error)) {
      setErrors({ visitedOn: EXISTS })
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

  const submit = (event: FormEvent, items: Checklist['items']) => {
    event.preventDefault()
    if (sending.current) return
    setFailure(null)
    const invalid: Partial<Record<Field, string>> = {}
    if (visitedOn.length !== 10 || visitedOn > seoulToday()) invalid.visitedOn = MESSAGES.visitedOn
    if (textLength(memo) > 2000 || !storable(memo)) invalid.memo = MESSAGES.memo
    setErrors(invalid)
    if (Object.keys(invalid).length > 0) return
    sending.current = true
    setSaving(true)
    const same = handlers.snapshot()
    createVisitLog(listingId, {
      visitedOn,
      checkedItemIds: items.map((item) => item.checklistItemId).filter((id) => checked.has(id)),
      memo: strip(memo) || null,
      score: score === '' ? null : Number(score),
    }).then(
      () => {
        if (!mounted.current) return
        // 매물 상세에서 열었으면 기록의 매물 상세로 돌아간다(research R10).
        if (state?.fromDetail) navigate(-1)
        else navigate(detailPath, { replace: true })
      },
      (error) => {
        sending.current = false
        onListingError(same, error, () => {
          setSaving(false)
          saveFailed(error)
        })
      },
    )
  }

  const control = (field: Field) => ({
    id: field,
    'aria-invalid': errors[field] ? true : undefined,
    'aria-describedby': errors[field] ? `${field}-error` : undefined,
  })
  const message = (field: Field) => errors[field] && <p id={`${field}-error`}>{errors[field]}</p>

  return (
    <>
      <button className="button" type="button" onClick={() => navigate(detailPath)}>
        {'<'}
      </button>
      {gone ? (
        <p>이미 삭제된 매물입니다.</p>
      ) : (
        <>
          {listing && checklist && (
            <>
              <h1>임장 기록 작성</h1>
              <p>{listing.ho === null ? listing.dong : `${listing.dong} ${listing.ho}`}</p>
              <p>{`작성자: ${myName ?? ''}(나)`}</p>
              <form noValidate onSubmit={(e) => submit(e, checklist.items)}>
                <label htmlFor="visitedOn">방문일</label>
                <input
                  {...control('visitedOn')}
                  className="input"
                  type="date"
                  value={visitedOn}
                  onChange={(e) => setVisitedOn(e.target.value)}
                />
                {message('visitedOn')}
                <h2>체크리스트</h2>
                {checklist.items.length === 0 && <p>체크할 항목이 없습니다. 항목 편집에서 추가하세요.</p>}
                {checklist.items.map(({ checklistItemId, label }) => (
                  <label key={checklistItemId} className="check">
                    <input type="checkbox" checked={checked.has(checklistItemId)} onChange={() => toggle(checklistItemId)} />
                    {label}
                  </label>
                ))}
                <label htmlFor="memo">메모</label>
                <textarea {...control('memo')} className="input" value={memo} onChange={(e) => setMemo(e.target.value)} />
                {message('memo')}
                <label htmlFor="score">점수 (1에서 5, 비워도 됩니다)</label>
                <select {...control('score')} className="select" value={score} onChange={(e) => setScore(e.target.value)}>
                  {['', '1', '2', '3', '4', '5'].map((value) => (
                    <option key={value} value={value}>
                      {value}
                    </option>
                  ))}
                </select>
                {message('score')}
                <button className="button" type="submit" disabled={saving}>
                  기록 저장
                </button>
              </form>
            </>
          )}
          {failure && <p>{failure}</p>}
        </>
      )}
    </>
  )
}
