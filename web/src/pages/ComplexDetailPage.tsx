import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import {
  addInterestComplex,
  getComplex,
  getTradeTrend,
  isNoHousehold,
  isUnauthenticated,
  listTrades,
  removeInterestComplex,
} from '../api/client'
import type { ComplexDetail, ListingSummary, Trade, TradePage, Trend } from '../api/client'
import { formatAmount, formatArea } from '../format'
import { TradeTrend } from './TradeTrend'

type Handlers = { snapshot: () => () => boolean; onNoHousehold: () => void; onUnauthenticated: () => void }

const RETRY = '잠시 후 다시 시도해 주세요.'
const REMOVED = '매물과 임장 기록은 남고, 다시 추가하면 보입니다. 이 단지의 거래 알림과 방문 알림은 멈춥니다.'
const TOAST_MS = 4000
const PAGE_SIZE = 20

// 단지가 바뀌면 부르는 쪽이 key를 바꿔 새로 마운트한다.
export function ComplexDetailPage({
  complexId,
  snapshot,
  onNoHousehold,
  onUnauthenticated,
}: { complexId: number } & Handlers) {
  const navigate = useNavigate()
  const [detail, setDetail] = useState<ComplexDetail | null>(null)
  const [failed, setFailed] = useState(false)
  const [area, setArea] = useState<number | null>(null)
  const [trend, setTrend] = useState<Trend | 'failed' | null>(null)
  const [trades, setTrades] = useState<TradePage | null>(null)
  const [tradesFailed, setTradesFailed] = useState(false)
  const [moreFailed, setMoreFailed] = useState(false)
  const [changing, setChanging] = useState(false)
  const [toast, setToast] = useState(false)
  const mounted = useRef(true)
  // 다시 읽은 상세가 그사이 고른 면적을 덮지 않게, 늦은 콜백은 렌더 때 값이 아니라 이 값을 본다
  const selected = useRef<number | null>(null)
  // 면적을 고를 때마다 올린다. 이전 면적의 실거래, 추이, 더 보기 응답은 버린다.
  const tradeSeq = useRef(0)
  const loadingMore = useRef(false)
  const sending = useRef(false)
  const toastTimer = useRef<number | undefined>(undefined)

  // 401과 403 NO_HOUSEHOLD는 화면을 떠난 뒤에 와도 같은 로그인 세션이면 처리한다. show는 화면이 남아 있을 때만 부른다(research R11).
  const onError = (same: () => boolean, error: unknown, show: () => void) => {
    if (isUnauthenticated(error)) {
      if (same()) onUnauthenticated()
      return
    }
    if (isNoHousehold(error) && same()) onNoHousehold()
    if (mounted.current) show()
  }

  const selectArea = (next: number) => {
    selected.current = next
    setArea(next)
    const mine = ++tradeSeq.current
    loadingMore.current = false
    setTrend(null)
    setTrades(null)
    setTradesFailed(false)
    setMoreFailed(false)
    const same = snapshot()
    const current = () => mounted.current && mine === tradeSeq.current
    listTrades(complexId, { area: next, limit: PAGE_SIZE }).then(
      (page) => current() && setTrades(page),
      (error) => onError(same, error, () => current() && setTradesFailed(true)),
    )
    getTradeTrend(complexId, next).then(
      (result) => current() && setTrend(result),
      (error) => onError(same, error, () => current() && setTrend('failed')),
    )
  }

  const loadDetail = () => {
    const same = snapshot()
    return getComplex(complexId).then(
      (next) => {
        if (!mounted.current) return
        setDetail(next)
        if (selected.current === null && next.areas.length > 0) selectArea(next.areas[0])
      },
      (error) => onError(same, error, () => setFailed(true)),
    )
  }

  useEffect(() => {
    mounted.current = true
    loadDetail()
    return () => {
      mounted.current = false
      window.clearTimeout(toastTimer.current)
    }
  }, [])

  const loadMore = (shown: TradePage, cursor: string) => {
    if (loadingMore.current || area === null) return
    loadingMore.current = true
    setMoreFailed(false)
    const mine = tradeSeq.current
    const same = snapshot()
    const current = () => mounted.current && mine === tradeSeq.current
    listTrades(complexId, { area, limit: PAGE_SIZE, cursor }).then(
      (page) => {
        if (!current()) return
        loadingMore.current = false
        setTrades({ items: [...shown.items, ...page.items], nextCursor: page.nextCursor })
      },
      (error) => {
        if (mine === tradeSeq.current) loadingMore.current = false
        onError(same, error, () => current() && setMoreFailed(true))
      },
    )
  }

  // 추가와 빼기. 204 뒤 단지 상세를 다시 읽을 때까지 버튼을 막는다.
  const changeInterest = (interest: boolean) => {
    if (sending.current) return
    sending.current = true
    setChanging(true)
    setFailed(false)
    setToast(false)
    window.clearTimeout(toastTimer.current)
    const same = snapshot()
    const done = () => {
      sending.current = false
      setChanging(false)
    }
    const send = interest ? addInterestComplex : removeInterestComplex
    send(complexId).then(
      () => {
        if (!mounted.current) return
        if (!interest) {
          setToast(true)
          toastTimer.current = window.setTimeout(() => setToast(false), TOAST_MS)
        }
        loadDetail().then(done)
      },
      (error) => {
        done()
        onError(same, error, () => setFailed(true))
      },
    )
  }

  return (
    <>
      <button className="button" type="button" onClick={() => navigate('/')}>
        {'<'}
      </button>
      {detail && <h1>{detail.name}</h1>}
      {detail && (
        <button className="button" type="button" disabled={changing} onClick={() => changeInterest(!detail.interest)}>
          {detail.interest ? '관심 단지에서 빼기' : '임장 후보로 추가'}
        </button>
      )}
      {failed && <p>{RETRY}</p>}
      {detail && (
        <>
          {!detail.interest && detail.remainingListingCount > 0 && (
            <p>
              {`등록한 매물 ${detail.remainingListingCount}건` +
                (detail.remainingVisitLogCount > 0 ? `과 임장 기록 ${detail.remainingVisitLogCount}개가` : '이') +
                ' 남아 있습니다. 임장 후보로 다시 추가하면 보입니다.'}
            </p>
          )}
          {detail.areas.length > 0 && area !== null && (
            <>
              <h2>실거래 추이</h2>
              <label htmlFor="area">면적</label>
              <select id="area" className="select" value={String(area)} onChange={(e) => selectArea(Number(e.target.value))}>
                {detail.areas.map((a) => (
                  <option key={a} value={String(a)}>
                    {formatArea(a)}
                  </option>
                ))}
              </select>
              <TradeTrend area={area} trend={trend} />
            </>
          )}
          <h2>최근 실거래</h2>
          {detail.areas.length === 0 ? (
            <p>이 면적의 거래가 없습니다.</p>
          ) : (
            <>
              {tradesFailed && <p>{RETRY}</p>}
              {trades?.items.length === 0 && <p>이 면적의 거래가 없습니다.</p>}
              <ul className="list">
                {trades?.items.map((trade) => (
                  <li key={trade.tradeId}>{tradeLine(trade)}</li>
                ))}
              </ul>
              {moreFailed && <p>{RETRY}</p>}
              {trades?.nextCursor != null && (
                <button className="button" type="button" onClick={() => loadMore(trades, trades.nextCursor!)}>
                  더 보기
                </button>
              )}
            </>
          )}
          {detail.interest && (
            <>
              <h2>등록한 매물</h2>
              <Listings complexId={complexId} listings={detail.listings ?? []} />
              <button className="button" type="button" onClick={() => navigate(`/complexes/${complexId}/listings/new`)}>
                매물 등록
              </button>
            </>
          )}
        </>
      )}
      {toast && (
        <p className="toast" role="status">
          {REMOVED}
        </p>
      )}
    </>
  )
}

const tradeLine = ({ dealDate, floor, exclusiveArea, amount, canceled, sameKeyCount }: Trade) =>
  `${dealDate} ${floor}층 ${formatArea(exclusiveArea)} ${formatAmount(amount)}` +
  (canceled ? ' (해제)' : '') +
  (sameKeyCount >= 2 ? ` (${sameKeyCount}건)` : '')

function Listings({ complexId, listings }: { complexId: number; listings: ListingSummary[] }) {
  const navigate = useNavigate()
  if (listings.length === 0) return <p>등록한 매물이 없습니다.</p>
  return (
    <ul className="list">
      {listings.map(({ listingId, dong, ho, exclusiveArea, status }) => (
        <li key={listingId}>
          <button className="item" type="button" onClick={() => navigate(`/complexes/${complexId}/listings/${listingId}`)}>
            <strong>{ho === null ? dong : `${dong} ${ho}`}</strong>
            <span>{formatArea(exclusiveArea)}</span>
            <span>{status}</span>
          </button>
        </li>
      ))}
    </ul>
  )
}
