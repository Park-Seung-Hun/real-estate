import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { useLocation, useNavigate } from 'react-router'
import {
  ApiError,
  createVisitLog,
  deleteVisitLog,
  deleteVisitPhoto,
  getChecklist,
  getListing,
  isComplexNotInterest,
  isNotFound,
  isVisitLogExists,
  isVisitPhotoLimit,
  listVisitLogs,
  updateVisitLog,
  uploadVisitPhoto,
} from '../api/client'
import type { Checklist, Listing, VisitLog } from '../api/client'
import { seoulToday, storable, strip, textLength } from '../format'
import { toPhoto } from '../photo'
import type { PickedPhoto } from '../photo'
import { ChecklistEditor } from './ChecklistEditor'
import { GONE_MS, useListingErrors } from './useListingErrors'
import type { Handlers } from './useListingErrors'
import { VisitPhotoFields } from './VisitPhotoFields'

const RETRY = '잠시 후 다시 시도해 주세요.'
const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'
const EXISTS = '같은 방문일의 내 기록이 이미 있습니다. 그 기록을 수정하세요.'
const MAX_PHOTOS = 10
const PHOTO_LIMIT = '사진은 기록 하나에 10장까지 추가할 수 있습니다.'
const PHOTO_UNUSABLE = '사용할 수 없는 사진입니다. 다른 사진을 골라 주세요.'

const MESSAGES = {
  visitedOn: '방문일은 오늘이나 그 이전 날짜로 입력해 주세요.',
  memo: '메모는 2,000자 이하로 입력해 주세요.',
  score: '점수는 1에서 5 사이여야 합니다.',
}
type Field = keyof typeof MESSAGES
const FIELDS = Object.keys(MESSAGES) as Field[]

const toggled = <T,>(set: ReadonlySet<T>, value: T) => {
  const next = new Set(set)
  if (!next.delete(value)) next.add(value)
  return next
}

// 기록 삭제와 사진 삭제의 확인 창
function DeleteDialog({
  label,
  warning,
  disabled,
  onDelete,
  onCancel,
}: {
  label: string
  warning: string
  disabled: boolean
  onDelete: () => void
  onCancel: () => void
}) {
  return (
    <div className="sheet-backdrop">
      <div className="sheet" role="dialog" aria-modal="true" aria-label={label}>
        <p>{warning}</p>
        <button className="button" type="button" disabled={disabled} onClick={onDelete}>
          삭제
        </button>
        {/* 보낸 삭제는 되돌릴 수 없어 응답 전에는 취소도 막는다 */}
        <button className="button" type="button" disabled={disabled} onClick={onCancel}>
          취소
        </button>
      </div>
    </div>
  )
}

// 매물이나 기록이 바뀌면 부르는 쪽이 key를 바꿔 새로 마운트한다. visitLogId가 있으면 수정 모드다.
export function VisitLogFormPage({
  complexId,
  listingId,
  visitLogId,
  myName,
  ...handlers
}: { complexId: number; listingId: number; visitLogId?: number; myName: string | null } & Handlers) {
  const navigate = useNavigate()
  const { state, pathname } = useLocation()
  const editing = visitLogId !== undefined
  const detailPath = `/complexes/${complexId}/listings/${listingId}`
  const [listing, setListing] = useState<Listing | null>(null)
  const [checklist, setChecklist] = useState<Checklist | null>(null)
  const [visitedOn, setVisitedOn] = useState(seoulToday)
  const [checked, setChecked] = useState<ReadonlySet<number>>(new Set())
  // 수정 모드에서 읽은 내 기록, 저장된 이름으로 체크한 항목, 삭제 확인 창, 삭제된 기록
  const [saved, setSaved] = useState<VisitLog | null>(null)
  const [checkedLabels, setCheckedLabels] = useState<ReadonlySet<string>>(new Set())
  const [confirming, setConfirming] = useState(false)
  const [logGone, setLogGone] = useState(false)
  const [memo, setMemo] = useState('')
  const [score, setScore] = useState('')
  const [errors, setErrors] = useState<Partial<Record<Field, string>>>({})
  const [failure, setFailure] = useState<string | null>(null)
  // 저장, 삭제, 업로드의 응답 전. 버튼과 입력란이 비활성이다
  const [saving, setSaving] = useState(false)
  // 고른 사진을 줄이는 동안. 버튼만 비활성이다
  const [reading, setReading] = useState(false)
  // 이 화면에서 저장한 기록의 번호. 있으면 다시 눌러도 기록을 보내지 않고 남은 사진만 업로드한다(research R9)
  const [savedId, setSavedId] = useState<number | null>(null)
  const [photoIds, setPhotoIds] = useState<number[]>([])
  const [picked, setPicked] = useState<PickedPhoto[]>([])
  // 삭제 확인 창을 연 저장된 사진의 번호
  const [confirmingPhotoId, setConfirmingPhotoId] = useState<number | null>(null)
  const [photoNotice, setPhotoNotice] = useState<string | null>(null)
  const [progress, setProgress] = useState<string | null>(null)
  const [uploadFailed, setUploadFailed] = useState(false)
  // 체크리스트 완료나 다시 불러오기의 응답 대기. 편집 화면을 다시 열어도 이어진다
  const [waiting, setWaiting] = useState(false)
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
          navigate(
            `/complexes/${next.complexId}/listings/${listingId}/visit-logs/${editing ? `${visitLogId}/edit` : 'new'}`,
            { replace: true, state },
          )
        else setListing(next)
      },
      (error) => onListingError(same, error, loadFailed),
    )
    if (!editing) {
      getChecklist().then(
        (next) => mounted.current && setChecklist(next),
        (error) => onError(same, error, loadFailed),
      )
      return
    }
    listVisitLogs(listingId).then(
      ({ visitLogs }) => {
        if (!mounted.current) return
        const log = visitLogs.find((next) => next.visitLogId === visitLogId)
        if (!log) setLogGone(true)
        else if (!log.mine) navigate(detailPath, { replace: true })
        else {
          setSaved(log)
          setVisitedOn(log.visitedOn)
          setCheckedLabels(new Set(log.checks.filter((check) => check.checked).map((check) => check.label)))
          setMemo(log.memo ?? '')
          setScore(log.score === null ? '' : String(log.score))
          setPhotoIds(log.visitPhotoIds)
        }
      },
      (error) => onListingError(same, error, loadFailed),
    )
  }, [])

  // 삭제된 기록이면 안내를 보인 뒤 매물 상세로 간다. 그 전에 화면을 떠나면 가지 않는다.
  useEffect(() => {
    if (!logGone) return
    const timer = window.setTimeout(() => navigate(detailPath, { replace: true }), GONE_MS)
    return () => window.clearTimeout(timer)
  }, [logGone])

  // 매물 상세에서 열었으면 기록의 매물 상세로 돌아간다(research R10).
  const done = () => {
    if (!mounted.current) return
    if (state?.fromDetail) navigate(-1)
    else navigate(detailPath, { replace: true })
  }

  // 기록 수정과 기록 삭제와 업로드의 404는 매물이 아니라 기록이 삭제된 것이다(research R11).
  const changeFailed = (same: () => boolean, error: unknown, show: () => void) =>
    onError(same, error, () => {
      if (isNotFound(error)) setLogGone(true)
      else if (isComplexNotInterest(error)) navigate(`/complexes/${complexId}`, { replace: true })
      else show()
    })

  // 저장과 삭제는 응답 전에 한 번만 보낸다.
  const send = <T,>(request: () => Promise<T>, succeeded: (result: T) => void, failed: (error: unknown) => void) => {
    sending.current = true
    setSaving(true)
    const same = handlers.snapshot()
    request().then(succeeded, (error) => {
      sending.current = false
      const report = editing ? changeFailed : onListingError
      report(same, error, () => {
        setSaving(false)
        failed(error)
      })
    })
  }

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

  // 고른 사진을 앞에서부터 한 장씩 보낸다. 실패하면 멈추고, 화면을 떠났으면 다음 사진을 보내지 않는다(research R9).
  const upload = async (id: number) => {
    sending.current = true
    setSaving(true)
    setUploadFailed(false)
    for (const [index, { blob }] of picked.entries()) {
      if (!mounted.current) return
      setProgress(`사진을 업로드하고 있습니다. (${index + 1}/${picked.length})`)
      const same = handlers.snapshot()
      try {
        const photoId = await uploadVisitPhoto(id, blob)
        setPhotoIds((previous) => [...previous, photoId])
        setPicked((previous) => previous.slice(1))
      } catch (error) {
        sending.current = false
        changeFailed(same, error, () => {
          setSaving(false)
          setProgress(null)
          setUploadFailed(true)
          if (isVisitPhotoLimit(error)) setPhotoNotice(PHOTO_LIMIT)
          else if (error instanceof ApiError && error.status === 400) setPhotoNotice(PHOTO_UNUSABLE)
        })
        return
      }
    }
    done()
  }

  // 읽을 수 없는 파일은 세지 않고, 자리가 찬 뒤 읽을 수 있는 사진이 더 나오면 멈춘다(research R9).
  const pick = async (files: File[]) => {
    if (sending.current) return
    sending.current = true
    setReading(true)
    setPhotoNotice(null)
    let room = MAX_PHOTOS - photoIds.length - picked.length
    let notice: string | null = null
    for (const file of files) {
      const photo = await toPhoto(file)
      if (!mounted.current) return
      if (!photo) {
        notice = PHOTO_UNUSABLE
        continue
      }
      if (room === 0) {
        notice = PHOTO_LIMIT
        break
      }
      room -= 1
      setPicked((previous) => [...previous, photo])
    }
    sending.current = false
    setReading(false)
    setPhotoNotice(notice)
  }

  const unpick = (index: number) => {
    setPhotoNotice(null)
    setPicked((previous) => previous.filter((_, at) => at !== index))
    // 남은 사진이 없어진 뒤 새로 고른 사진은 업로드에 실패한 사진이 아니다
    if (picked.length === 1) setUploadFailed(false)
  }

  const submit = (event: FormEvent) => {
    event.preventDefault()
    if (sending.current) return
    setFailure(null)
    setPhotoNotice(null)
    if (savedId !== null) {
      void upload(savedId)
      return
    }
    const invalid: Partial<Record<Field, string>> = {}
    if (visitedOn.length !== 10 || visitedOn > seoulToday()) invalid.visitedOn = MESSAGES.visitedOn
    if (textLength(memo) > 2000 || !storable(memo)) invalid.memo = MESSAGES.memo
    setErrors(invalid)
    if (Object.keys(invalid).length > 0) return
    const input = { visitedOn, memo: strip(memo) || null, score: score === '' ? null : Number(score) }
    send(
      () =>
        visitLogId === undefined
          ? createVisitLog(listingId, {
              ...input,
              checkedItemIds: (checklist?.items ?? []).map((item) => item.checklistItemId).filter((id) => checked.has(id)),
            })
          : updateVisitLog(visitLogId, {
              ...input,
              checkedLabels: (saved?.checks ?? []).map((check) => check.label).filter((label) => checkedLabels.has(label)),
            }).then(() => visitLogId),
      (id) => {
        setSavedId(id)
        void upload(id)
      },
      saveFailed,
    )
  }

  const remove = (id: number) => {
    if (sending.current) return
    setFailure(null)
    send(
      () => deleteVisitLog(id),
      done,
      () => {
        setConfirming(false)
        setFailure(RETRY)
      },
    )
  }

  // 여기의 404는 기록이 아니라 사진이 이미 삭제된 것이라 changeFailed로 보내지 않는다(research R10).
  const removePhoto = (id: number) => {
    if (sending.current) return
    sending.current = true
    setSaving(true)
    setPhotoNotice(null)
    const same = handlers.snapshot()
    const finish = () => {
      sending.current = false
      setSaving(false)
      setConfirmingPhotoId(null)
    }
    const removed = () => {
      finish()
      setPhotoIds((previous) => previous.filter((photoId) => photoId !== id))
    }
    deleteVisitPhoto(id).then(removed, (error) =>
      onError(same, error, () => {
        if (isNotFound(error)) removed()
        else if (isComplexNotInterest(error)) navigate(`/complexes/${complexId}`, { replace: true })
        else {
          finish()
          setPhotoNotice(RETRY)
        }
      }),
    )
  }

  // 수정 모드는 지금 가구의 항목이 아니라 기록에 저장된 이름과 순서다.
  const boxes = editing
    ? saved?.checks.map(({ label }) => ({
        key: label,
        label,
        checked: checkedLabels.has(label),
        toggle: () => setCheckedLabels((previous) => toggled(previous, label)),
      }))
    : checklist?.items.map(({ checklistItemId, label }) => ({
        key: checklistItemId,
        label,
        checked: checked.has(checklistItemId),
        toggle: () => setChecked((previous) => toggled(previous, checklistItemId)),
      }))

  const control = (field: Field) => ({
    id: field,
    disabled: saving || savedId !== null,
    'aria-invalid': errors[field] ? true : undefined,
    'aria-describedby': errors[field] ? `${field}-error` : undefined,
  })
  const message = (field: Field) => errors[field] && <p id={`${field}-error`}>{errors[field]}</p>

  // 편집 화면은 같은 주소의 방문 기록 한 칸이다. 이 컴포넌트가 내려가지 않아 입력이 남는다(research R10).
  if (!editing && !gone && state?.checklist && checklist)
    return (
      <ChecklistEditor
        checklist={checklist}
        waiting={waiting}
        onWaiting={setWaiting}
        onChecklist={setChecklist}
        snapshot={handlers.snapshot}
        onError={onError}
      />
    )

  return (
    <>
      <button className="button" type="button" onClick={() => navigate(detailPath)}>
        {'<'}
      </button>
      {gone ? (
        <p>이미 삭제된 매물입니다.</p>
      ) : logGone ? (
        <p>이미 삭제된 임장 기록입니다.</p>
      ) : (
        <>
          {listing && boxes && (
            <>
              <h1>{editing ? '임장 기록 수정' : '임장 기록 작성'}</h1>
              <p>{listing.ho === null ? listing.dong : `${listing.dong} ${listing.ho}`}</p>
              <p>{`작성자: ${myName ?? ''}(나)`}</p>
              <form noValidate onSubmit={submit}>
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
                {!editing && (
                  // 저장 중에 열면 저장 뒤의 이동이 편집 화면의 기록 칸에서 일어난다
                  <button
                    className="button"
                    type="button"
                    disabled={saving || reading || savedId !== null}
                    onClick={() => navigate(pathname, { state: { ...state, checklist: true } })}
                  >
                    항목 편집
                  </button>
                )}
                {!editing && boxes.length === 0 && <p>체크할 항목이 없습니다. 항목 편집에서 추가하세요.</p>}
                {boxes.map((box) => (
                  <label key={box.key} className="check">
                    <input type="checkbox" checked={box.checked} disabled={saving || savedId !== null} onChange={box.toggle} />
                    {box.label}
                  </label>
                ))}
                <VisitPhotoFields
                  saved={photoIds}
                  picked={picked}
                  disabled={saving || reading}
                  notice={photoNotice}
                  onPick={pick}
                  onRemove={unpick}
                  onDelete={setConfirmingPhotoId}
                />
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
                {progress && <p role="status">{progress}</p>}
                {uploadFailed && (
                  <p>{`기록은 저장했습니다. 사진 ${picked.length}장을 업로드하지 못했습니다. 다시 시도하세요.`}</p>
                )}
                <button className="button" type="submit" disabled={saving || reading}>
                  기록 저장
                </button>
              </form>
              {editing && (
                <button className="button" type="button" disabled={saving || reading} onClick={() => setConfirming(true)}>
                  기록 삭제
                </button>
              )}
              {editing && confirming && (
                <DeleteDialog
                  label="기록 삭제"
                  warning="임장 기록이 삭제되고 되돌릴 수 없습니다."
                  disabled={saving || reading}
                  onDelete={() => remove(visitLogId)}
                  onCancel={() => setConfirming(false)}
                />
              )}
              {confirmingPhotoId !== null && (
                <DeleteDialog
                  label="사진 삭제"
                  warning="사진이 삭제되고 되돌릴 수 없습니다."
                  disabled={saving || reading}
                  onDelete={() => removePhoto(confirmingPhotoId)}
                  onCancel={() => setConfirmingPhotoId(null)}
                />
              )}
            </>
          )}
          {failure && <p>{failure}</p>}
        </>
      )}
    </>
  )
}
