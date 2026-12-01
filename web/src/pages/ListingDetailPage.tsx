import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { getListing, isNoHousehold, isUnauthenticated } from '../api/client'
import type { Listing } from '../api/client'
import { formatAmount, formatArea } from '../format'

type Handlers = { snapshot: () => () => boolean; onNoHousehold: () => void; onUnauthenticated: () => void }

// 매물이 바뀌면 부르는 쪽이 key를 바꿔 새로 마운트한다. complexId는 주소의 단지 번호다.
export function ListingDetailPage({
  complexId,
  listingId,
  snapshot,
  onNoHousehold,
  onUnauthenticated,
}: { complexId: number; listingId: number } & Handlers) {
  const navigate = useNavigate()
  const [listing, setListing] = useState<Listing | null>(null)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    let active = true
    const same = snapshot()
    getListing(listingId).then(
      (next) => active && setListing(next),
      (error) => {
        // 401과 403 NO_HOUSEHOLD는 화면을 떠난 뒤에 와도 같은 로그인 세션이면 처리한다(research R11).
        if (isUnauthenticated(error)) {
          if (same()) onUnauthenticated()
          return
        }
        if (isNoHousehold(error) && same()) onNoHousehold()
        if (active) setFailed(true)
      },
    )
    return () => {
      active = false
    }
  }, [])

  return (
    <>
      <button className="button" type="button" onClick={() => navigate(`/complexes/${complexId}`)}>
        {'<'}
      </button>
      {failed && <p>잠시 후 다시 시도해 주세요.</p>}
      {listing && (
        <>
          <h1>{listing.complexName}</h1>
          <p>{listing.ho === null ? listing.dong : `${listing.dong} ${listing.ho}`}</p>
          <p>{formatArea(listing.exclusiveArea)}</p>
          <p>{listing.visitAt === null ? '방문 일시 없음' : listing.visitAt.replace('T', ' ')}</p>
          <p>{listing.status}</p>
          <p>주소</p>
          <p>{listing.address}</p>
          <p>{`${formatAmount(listing.askingPrice.amount)} (${listing.askingPrice.source}, ${listing.askingPrice.checkedOn})`}</p>
        </>
      )}
    </>
  )
}
