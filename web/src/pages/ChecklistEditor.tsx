import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { ApiError, getChecklist, isChecklistModified, saveChecklist } from '../api/client'
import type { Checklist } from '../api/client'
import { storable, strip, textLength } from '../format'
import type { Handlers } from './useListingErrors'

const RETRY = '잠시 후 다시 시도해 주세요.'
const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'
const LABEL = '항목 이름은 1자 이상 20자 이하로 입력해 주세요.'
const SAME_LABEL = '같은 이름의 항목이 있습니다.'
const TOO_MANY = '항목은 30개까지 둘 수 있습니다.'
const MAX_ITEMS = 30

// key는 화면 안에서만 쓴다. 순서를 key로 쓰면 옮길 때 초점이 다른 항목으로 간다
type Row = { key: number; checklistItemId?: number; label: string }
let lastKey = 0
const row = (item: Omit<Row, 'key'>): Row => ({ ...item, key: ++lastKey })

// 작성 화면의 목록을 마운트할 때의 값으로 편집한다. 응답 전에 떠나면 완료의 200만 작성 화면에 반영한다(research R11).
export function ChecklistEditor({
  checklist,
  waiting,
  onWaiting,
  onChecklist,
  snapshot,
  onError,
}: {
  checklist: Checklist
  waiting: boolean
  onWaiting: (waiting: boolean) => void
  onChecklist: (next: Checklist) => void
  snapshot: Handlers['snapshot']
  onError: (same: () => boolean, error: unknown, show: () => void) => void
}) {
  const navigate = useNavigate()
  const [version, setVersion] = useState(checklist.version)
  const [items, setItems] = useState(() => checklist.items.map(row))
  const [added, setAdded] = useState('')
  const [errors, setErrors] = useState<ReadonlyMap<number, string>>(new Map())
  const [tooMany, setTooMany] = useState(false)
  const [failure, setFailure] = useState<string | null>(null)
  const [conflict, setConflict] = useState(false)
  const mounted = useRef(true)

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])

  const move = (from: number, to: number) => {
    const next = [...items]
    ;[next[from], next[to]] = [next[to], next[from]]
    setItems(next)
  }

  // 새 항목 입력란의 글자를 목록 끝으로 옮긴 목록을 준다. 이미 30개라 옮기지 못하면 null이다.
  const takeAdded = () => {
    setTooMany(false)
    if (!strip(added)) return items
    if (items.length >= MAX_ITEMS) {
      setTooMany(true)
      return null
    }
    const next = [...items, row({ label: added })]
    setItems(next)
    setAdded('')
    return next
  }

  const request = <T,>(send: () => Promise<T>, done: (value: T) => void, failed: (error: unknown) => void) => {
    setFailure(null)
    onWaiting(true)
    const same = snapshot()
    send().then(
      (value) => {
        onWaiting(false)
        done(value)
      },
      (error) => {
        onWaiting(false)
        onError(same, error, () => mounted.current && failed(error))
      },
    )
  }

  const save = () => {
    const sent = takeAdded()
    if (!sent) return
    const labels = sent.map((item) => strip(item.label))
    const invalid = new Map<number, string>()
    sent.forEach(({ key }, i) => {
      const length = textLength(labels[i])
      if (length < 1 || length > 20 || !storable(labels[i])) invalid.set(key, LABEL)
      else if (labels.indexOf(labels[i]) < i) invalid.set(key, SAME_LABEL)
    })
    setErrors(invalid)
    if (invalid.size > 0) return
    request(
      () =>
        saveChecklist({
          version,
          items: sent.map(({ checklistItemId }, i) => ({ checklistItemId, label: labels[i] })),
        }),
      (next) => {
        onChecklist(next)
        if (mounted.current) navigate(-1)
      },
      (error) => {
        if (isChecklistModified(error)) setConflict(true)
        else if (!(error instanceof ApiError) || error.status !== 400) setFailure(SAVE_FAILED)
        else if (error.pointer === '#/items') setTooMany(true)
        else {
          const index = /^#\/items\/(\d+)\/label$/.exec(error.pointer ?? '')?.[1]
          if (index === undefined) setFailure(RETRY)
          else setErrors(new Map([[sent[Number(index)].key, LABEL]]))
        }
      },
    )
  }

  const reload = () =>
    request(
      getChecklist,
      (next) => {
        if (!mounted.current) return
        onChecklist(next)
        setVersion(next.version)
        setItems(next.items.map(row))
        setErrors(new Map())
        setTooMany(false)
        setConflict(false)
      },
      () => setFailure(RETRY),
    )

  return (
    <>
      <button className="button" type="button" onClick={() => navigate(-1)}>
        {'<'}
      </button>
      <h1>체크리스트 편집</h1>
      <ul className="list">
        {items.map((item, i) => {
          const error = errors.get(item.key)
          const name = `${i + 1}번 항목`
          return (
            <li key={item.key}>
              <input
                className="input"
                aria-label={`${name} 이름`}
                aria-invalid={error ? true : undefined}
                aria-describedby={error ? `item-${item.key}-error` : undefined}
                value={item.label}
                onChange={(e) =>
                  setItems(items.map((other) => (other === item ? { ...item, label: e.target.value } : other)))
                }
              />
              {error && <p id={`item-${item.key}-error`}>{error}</p>}
              <div className="row">
                <button
                  className="button"
                  type="button"
                  aria-label={`${name} 올리기`}
                  disabled={i === 0}
                  onClick={() => move(i, i - 1)}
                >
                  올리기
                </button>
                <button
                  className="button"
                  type="button"
                  aria-label={`${name} 내리기`}
                  disabled={i === items.length - 1}
                  onClick={() => move(i, i + 1)}
                >
                  내리기
                </button>
                <button
                  className="button"
                  type="button"
                  aria-label={`${name} 삭제`}
                  onClick={() => {
                    setTooMany(false)
                    setItems(items.filter((other) => other !== item))
                  }}
                >
                  삭제
                </button>
              </div>
            </li>
          )
        })}
      </ul>
      {tooMany && <p>{TOO_MANY}</p>}
      <label htmlFor="newItem">새 항목</label>
      <input
        id="newItem"
        className="input"
        placeholder="새 항목 이름"
        value={added}
        onChange={(e) => setAdded(e.target.value)}
      />
      <button className="button" type="button" onClick={takeAdded}>
        항목 추가
      </button>
      <p>이미 저장한 기록의 체크 결과는 그대로 남습니다</p>
      <button className="button" type="button" disabled={waiting} onClick={save}>
        완료
      </button>
      {failure && <p>{failure}</p>}
      {conflict && (
        <>
          <p>다른 구성원이 먼저 고쳤습니다. 다시 불러온 뒤 고치세요.</p>
          <button className="button" type="button" disabled={waiting} onClick={reload}>
            다시 불러오기
          </button>
        </>
      )}
    </>
  )
}
