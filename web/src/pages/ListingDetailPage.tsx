import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { getListing, getListingLocation, isNoHousehold, isUnauthenticated, updateListingStatus } from '../api/client'
import type { Listing, ListingStatus } from '../api/client'
import { formatAmount, formatArea } from '../format'
import { AskingPriceSheet } from './AskingPriceSheet'
import { LocationMap } from './LocationMap'
import { useListingErrors } from './useListingErrors'
import type { Handlers } from './useListingErrors'
import { VisitLogs } from './VisitLogs'

const STATUSES: ListingStatus[] = ['검토 중', '보류', '포기', '계약']

// 매물이 바뀌면 부르는 쪽이 key를 바꿔 새로 마운트한다. complexId는 주소의 단지 번호다.
export function ListingDetailPage({
  complexId,
  listingId,
  ...handlers
}: { complexId: number; listingId: number } & Handlers) {
  const navigate = useNavigate()
  const [listing, setListing] = useState<Listing | null>(null)
  const [failed, setFailed] = useState(false)
  // 응답을 기다리는 상태 값
  const [pending, setPending] = useState<ListingStatus | null>(null)
  const sending = useRef(false)
  const [adding, setAdding] = useState(false)
  // 가장 나중에 보낸 조회의 응답만 보인다.
  const loadSeq = useRef(0)
  const { gone, mounted, onError, onListingError } = useListingErrors(complexId, handlers)

  const load = () => {
    const mine = ++loadSeq.current
    const same = handlers.snapshot()
    getListing(listingId).then(
      (next) => {
        if (!mounted.current || mine !== loadSeq.current) return
        // 주소의 단지 번호가 매물의 단지와 다르면 주소를 바꾼다.
        if (next.complexId !== complexId) navigate(`/complexes/${next.complexId}/listings/${listingId}`, { replace: true })
        else setListing(next)
      },
      (error) => {
        // 뒤에 보낸 조회가 있으면 이 실패는 버린다. 401과 403 NO_HOUSEHOLD는 그래도 처리한다.
        if (mine !== loadSeq.current && !isUnauthenticated(error) && !isNoHousehold(error)) return
        onListingError(same, error, () => setFailed(true))
      },
    )
  }

  useEffect(load, [])

  const changeStatus = (status: ListingStatus) => {
    if (sending.current) return
    sending.current = true
    setPending(status)
    setFailed(false)
    const same = handlers.snapshot()
    const done = () => {
      sending.current = false
      setPending(null)
    }
    updateListingStatus(listingId, status).then(
      () => {
        if (!mounted.current) return
        done()
        setListing((previous) => previous && { ...previous, status })
        load()
      },
      (error) => {
        done()
        onListingError(same, error, () => setFailed(true))
      },
    )
  }

  const priceSaved = () => {
    if (!mounted.current) return
    setAdding(false)
    setFailed(false)
    load()
  }

  return (
    <>
      <button className="button" type="button" onClick={() => navigate(`/complexes/${complexId}`)}>
        {'<'}
      </button>
      {gone && <p>이미 삭제된 매물입니다.</p>}
      {!gone && failed && <p>잠시 후 다시 시도해 주세요.</p>}
      {!gone && listing && (
        <>
          <h1>{listing.complexName}</h1>
          <p>{listing.ho === null ? listing.dong : `${listing.dong} ${listing.ho}`}</p>
          <p>{formatArea(listing.exclusiveArea)}</p>
          <p>{listing.visitAt === null ? '방문 일시 없음' : listing.visitAt.replace('T', ' ')}</p>
          <button
            className="button"
            type="button"
            onClick={() => navigate(`/complexes/${complexId}/listings/${listingId}/visit-logs/new`, { state: { fromDetail: true } })}
          >
            임장 기록 작성
          </button>
          <label htmlFor="status">상태</label>
          <select
            id="status"
            className="select"
            value={pending ?? listing.status}
            disabled={pending !== null}
            onChange={(e) => changeStatus(e.target.value as ListingStatus)}
          >
            {STATUSES.map((status) => (
              <option key={status} value={status}>
                {status}
              </option>
            ))}
          </select>
          <p>주소</p>
          <p>{listing.address}</p>
          <LocationMap
            address={listing.address}
            locate={() => getListingLocation(listingId)}
            snapshot={handlers.snapshot}
            onError={onError}
          />
          <h2>호가와 최근 실거래</h2>
          <p>현재 호가</p>
          <p>{`${formatAmount(listing.askingPrice.amount)} (${listing.askingPrice.source}, ${listing.askingPrice.checkedOn})`}</p>
          <h3>같은 단지, 같은 면적의 최근 실거래</h3>
          {listing.recentTrades.length === 0 ? (
            <p>같은 면적의 최근 실거래가 없습니다.</p>
          ) : (
            <>
              <table className="compare">
                <thead>
                  <tr>
                    <th>계약일</th>
                    <th>층</th>
                    <th>금액</th>
                    <th>호가와 차이</th>
                  </tr>
                </thead>
                <tbody>
                  {listing.recentTrades.map(({ tradeId, dealDate, floor, amount, sameKeyCount }) => (
                    <tr key={tradeId}>
                      <td>{dealDate}</td>
                      <td>{`${floor}층`}</td>
                      <td>{sameKeyCount > 1 ? `${formatAmount(amount)} (${sameKeyCount}건)` : formatAmount(amount)}</td>
                      <td>{formatAmount(listing.askingPrice.amount - amount)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <p>차이는 호가에서 실거래가를 뺀 값</p>
            </>
          )}
          <p>해제된 거래는 제외했습니다.</p>
          <h2>호가 이력</h2>
          <button className="button" type="button" onClick={() => setAdding(true)}>
            호가 추가
          </button>
          <ul className="list">
            {listing.askingPrices.map(({ askingPriceId, amount, source, checkedOn }) => (
              <li key={askingPriceId}>
                <span>{`${checkedOn} ${formatAmount(amount)}`}</span> <span>{source}</span>
              </li>
            ))}
          </ul>
          <button
            className="button"
            type="button"
            // state는 저장 뒤 방문 기록을 한 칸 뒤로 갈지 정한다(research R11).
            onClick={() => navigate(`/complexes/${complexId}/listings/${listingId}/edit`, { state: { fromDetail: true } })}
          >
            매물 수정
          </button>
          <VisitLogs
            complexId={complexId}
            listingId={listingId}
            snapshot={handlers.snapshot}
            onListingError={onListingError}
          />
          {adding && (
            <AskingPriceSheet
              listingId={listingId}
              snapshot={handlers.snapshot}
              onListingError={onListingError}
              onSaved={priceSaved}
              onClose={() => setAdding(false)}
            />
          )}
        </>
      )}
    </>
  )
}
