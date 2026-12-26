import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { listVisitLogs } from '../api/client'
import type { VisitLog } from '../api/client'
import { formatDay } from '../format'
import type { Handlers } from './useListingErrors'
import { VisitPhoto } from './VisitPhoto'

const authorName = ({ authorLeft, mine, authorDisplayName }: VisitLog) => {
  if (authorLeft) return '나간 구성원'
  if (mine) return `${authorDisplayName ?? ''}(나)`
  return authorDisplayName ?? '이름 없는 구성원'
}

const dates = ({ visitedOn, createdAt, updatedAt }: VisitLog) => {
  const written =
    Date.parse(updatedAt) > Date.parse(createdAt) ? `${formatDay(updatedAt)} 수정` : `${formatDay(createdAt)} 작성`
  return `${formatDay(visitedOn)} 방문, ${written}`
}

// 매물 상세의 "임장 기록" 절. 실패 처리는 매물 상세의 것을 넘겨받는다.
export function VisitLogs({
  complexId,
  listingId,
  snapshot,
  onListingError,
}: {
  complexId: number
  listingId: number
  snapshot: Handlers['snapshot']
  onListingError: (same: () => boolean, error: unknown, show: () => void) => void
}) {
  const navigate = useNavigate()
  const [logs, setLogs] = useState<VisitLog[] | null>(null)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    let active = true
    const same = snapshot()
    listVisitLogs(listingId).then(
      ({ visitLogs }) => active && setLogs(visitLogs),
      (error) => onListingError(same, error, () => setFailed(true)),
    )
    return () => {
      active = false
    }
  }, [])

  return (
    <>
      <h2>임장 기록</h2>
      {failed && <p>잠시 후 다시 시도해 주세요.</p>}
      {logs?.length === 0 && <p>아직 임장 기록이 없습니다.</p>}
      {logs && logs.length > 0 && (
        <ul className="list">
          {logs.map((log) => (
            <li key={log.visitLogId} className="visit-log">
              <h3>{authorName(log)}</h3>
              {log.score !== null && <p>{`점수 ${log.score}`}</p>}
              <p>{dates(log)}</p>
              {log.mine && (
                <button
                  className="button"
                  type="button"
                  onClick={() =>
                    navigate(`/complexes/${complexId}/listings/${listingId}/visit-logs/${log.visitLogId}/edit`, {
                      state: { fromDetail: true },
                    })
                  }
                >
                  수정
                </button>
              )}
              {log.checks.map(({ label, checked }) => (
                <label key={label} className="check">
                  <input type="checkbox" disabled checked={checked} />
                  {label}
                </label>
              ))}
              {log.visitPhotoIds.length > 0 && (
                <div className="photos">
                  {log.visitPhotoIds.map((id, index) => (
                    <VisitPhoto key={id} visitPhotoId={id} order={index + 1} />
                  ))}
                </div>
              )}
              {log.memo !== null && <p className="memo">{`메모: ${log.memo}`}</p>}
            </li>
          ))}
        </ul>
      )}
    </>
  )
}
