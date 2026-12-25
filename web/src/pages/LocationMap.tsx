import { useEffect, useState } from 'react'
import { isNoHousehold, isUnauthenticated } from '../api/client'
import type { MapLocation } from '../api/client'
import type { Handlers } from './useListingErrors'

const FAILED = '지도를 불러오지 못했습니다. 잠시 후 다시 시도하세요.'
const NOTICES = {
  NOT_FOUND: '주소의 위치를 찾지 못했습니다. 주소를 확인하세요.',
  LIMIT_EXCEEDED: '오늘은 지도를 더 볼 수 없습니다. 내일 다시 확인하세요.',
  UNAVAILABLE: FAILED,
}

// 브이월드 정적 지도(research R1). 좌표는 경도가 먼저다.
function imageUrl({ lat, lng, mapKey, mapDomain }: MapLocation) {
  const query = new URLSearchParams({
    service: 'image',
    version: '2.0',
    request: 'GetMap',
    key: mapKey!,
    format: 'png',
    basemap: 'GRAPHIC',
    crs: 'EPSG:4326',
    center: `${lng},${lat}`,
    zoom: '16',
    size: '640,320',
    marker: `point:${lng} ${lat}`,
    ...(mapDomain !== null && { domain: mapDomain }),
  })
  return `https://api.vworld.kr/req/image?${query}`
}

type Props = {
  address: string | null
  locate: (address: string) => Promise<MapLocation>
  snapshot: Handlers['snapshot']
  onError: (same: () => boolean, error: unknown, show: () => void) => void
}

// 주소가 바뀌면 새로 만들어, 새 주소로 그린 첫 화면에도 앞 주소의 결과가 남지 않게 한다.
export function LocationMap(props: Props) {
  // 주소 없음(null)과 빈 주소가 같은 key가 되지 않게 JSON으로 적는다.
  return <AddressMap key={JSON.stringify(props.address)} {...props} />
}

// 그림 칸과 글 칸은 비어 있어도 그려 높이가 같게 한다(research R8).
function AddressMap({ address, locate, snapshot, onError }: Props) {
  const [location, setLocation] = useState<MapLocation | 'failed' | null>(null)

  // 다시 요청하는 기준은 주소뿐이다. locate는 렌더마다 새 함수일 수 있다.
  useEffect(() => {
    if (address === null) return
    let stale = false
    const same = snapshot()
    locate(address).then(
      (next) => {
        if (!stale) setLocation(next)
      },
      (error) => {
        // 401과 403 NO_HOUSEHOLD는 늦은 응답이어도 처리한다.
        if (stale && !isUnauthenticated(error) && !isNoHousehold(error)) return
        onError(same, error, () => {
          if (!stale) setLocation('failed')
        })
      },
    )
    return () => {
      stale = true
    }
  }, [address])

  const found = location !== 'failed' && location?.result === 'FOUND' ? location : null
  const notice =
    location === 'failed' ? FAILED : location && location.result !== 'FOUND' ? NOTICES[location.result] : null

  return (
    <div className="map">
      <div>
        {found && <img alt="매물 위치 지도" src={imageUrl(found)} onError={() => setLocation('failed')} />}
        {notice && <p>{notice}</p>}
      </div>
      <div>
        {found && (
          <>
            <p>출처: 브이월드</p>
            {found.matchedAddress !== null && <p>{`찾은 주소: ${found.matchedAddress}`}</p>}
          </>
        )}
      </div>
    </div>
  )
}
