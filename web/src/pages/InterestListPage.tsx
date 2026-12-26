import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { isNoHousehold, isUnauthenticated, listComplexCandidates, listInterestComplexes } from '../api/client'
import type { ComplexCandidate, InterestComplex } from '../api/client'
import { formatAmount, formatArea } from '../format'

type Handlers = { snapshot: () => () => boolean; onNoHousehold: () => void; onUnauthenticated: () => void }

const RETRY = '잠시 후 다시 시도해 주세요.'

// 마운트할 때 한 번 읽는다. null은 응답 전이다. snapshot은 렌더마다 새 함수라 effect의 의존값에 넣지 않는다.
function useList<T>(fetchList: () => Promise<T[]>, { snapshot, onNoHousehold, onUnauthenticated }: Handlers) {
  const [items, setItems] = useState<T[] | null>(null)
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    let active = true
    const same = snapshot()
    fetchList().then(
      (list) => active && setItems(list),
      // 401과 403 NO_HOUSEHOLD는 화면을 떠난 뒤에 와도 같은 로그인 세션이면 처리한다(research R11).
      (error) => {
        if (isUnauthenticated(error)) return same() && onUnauthenticated()
        if (isNoHousehold(error)) same() && onNoHousehold()
        // 403 뒤 다시 읽은 가구가 있음이면 이 화면이 그대로 남는다. 빈 자리로 두지 않는다
        if (active) setFailed(true)
      },
    )
    return () => {
      active = false
    }
  }, [])
  return { items, failed }
}

const interestComplexes = () => listInterestComplexes().then((body) => body.interestComplexes)
const complexCandidates = () => listComplexCandidates().then((body) => body.complexes)

export function InterestListPage({ onLogout, ...handlers }: { onLogout: () => void } & Handlers) {
  const navigate = useNavigate()
  const [adding, setAdding] = useState(false)
  return (
    <>
      <h1>관심 단지</h1>
      <InterestList {...handlers} />
      <button className="button" type="button" onClick={() => setAdding(true)}>
        단지 추가
      </button>
      <button className="button" type="button" onClick={() => navigate('/notification-settings')}>
        알림 설정
      </button>
      <button className="button" type="button" onClick={() => navigate('/household')}>
        가족 초대
      </button>
      <button className="button" type="button" onClick={onLogout}>
        로그아웃
      </button>
      {adding && <ComplexSheet onClose={() => setAdding(false)} {...handlers} />}
    </>
  )
}

function InterestList(handlers: Handlers) {
  const navigate = useNavigate()
  const { items, failed } = useList<InterestComplex>(interestComplexes, handlers)
  if (failed) return <p>{RETRY}</p>
  if (items === null) return null
  if (items.length === 0) return <p>아직 관심 단지가 없습니다. 단지 추가를 눌러 임장 후보를 고르세요.</p>
  return (
    <ul className="list">
      {items.map(({ complexId, name, listingCount, latestTrade }) => (
        <li key={complexId}>
          <button className="item" type="button" onClick={() => navigate(`/complexes/${complexId}`)}>
            <strong>{name}</strong>
            <span>{`매물 ${listingCount}건`}</span>
            {latestTrade ? (
              <>
                <span>{`최근 거래 ${latestTrade.dealDate}`}</span>
                <span>
                  {`${formatArea(latestTrade.exclusiveArea)} ${formatAmount(latestTrade.amount)}` +
                    (latestTrade.canceled ? ' (해제)' : '')}
                </span>
              </>
            ) : (
              <span>거래 없음</span>
            )}
          </button>
        </li>
      ))}
    </ul>
  )
}

// 열 때마다 새로 마운트해 다시 읽는다. 닫은 시트의 늦은 응답은 새 시트에 섞이지 않는다.
function ComplexSheet({ onClose, ...handlers }: { onClose: () => void } & Handlers) {
  const navigate = useNavigate()
  const { items, failed } = useList<ComplexCandidate>(complexCandidates, handlers)
  const [query, setQuery] = useState('')
  const found = items?.filter((c) => c.name.includes(query.trim()))
  return (
    <div className="sheet-backdrop">
      <div className="sheet" role="dialog" aria-modal="true" aria-label="단지 추가">
        <h2>단지 추가</h2>
        <input
          type="text"
          aria-label="단지 이름"
          placeholder="단지 이름"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
        {failed && <p>{RETRY}</p>}
        {items?.length === 0 && <p>불러온 단지가 없습니다. 실거래 수집이 끝난 뒤 다시 열어 주세요.</p>}
        {items && items.length > 0 && found?.length === 0 && <p>찾는 단지가 없습니다.</p>}
        <ul className="list">
          {found?.map(({ complexId, name, remainingListingCount }) => (
            <li key={complexId}>
              <button className="item" type="button" onClick={() => navigate(`/complexes/${complexId}`)}>
                <strong>{name}</strong>
                {remainingListingCount > 0 && <span>{`예전 관심 단지, 매물 ${remainingListingCount}건`}</span>}
              </button>
            </li>
          ))}
        </ul>
        <button className="button" type="button" onClick={onClose}>
          닫기
        </button>
      </div>
    </div>
  )
}
