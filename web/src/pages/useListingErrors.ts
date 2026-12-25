import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { isComplexNotInterest, isNoHousehold, isNotFound, isUnauthenticated } from '../api/client'

export type Handlers = { snapshot: () => () => boolean; onNoHousehold: () => void; onUnauthenticated: () => void }

export const GONE_MS = 2000

// 매물 화면들의 응답 처리. complexId는 주소의 단지 번호다.
export function useListingErrors(complexId: number, { onNoHousehold, onUnauthenticated }: Handlers) {
  const navigate = useNavigate()
  const [gone, setGone] = useState(false)
  const mounted = useRef(true)
  const toComplex = () => navigate(`/complexes/${complexId}`, { replace: true })

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])

  // 삭제된 매물이면 안내를 보인 뒤 단지 상세로 간다. 그 전에 화면을 떠나면 가지 않는다.
  useEffect(() => {
    if (!gone) return
    const timer = window.setTimeout(toComplex, GONE_MS)
    return () => window.clearTimeout(timer)
  }, [gone])

  // 401과 403 NO_HOUSEHOLD는 화면을 떠난 뒤에 와도 같은 로그인 세션이면 처리한다. show는 화면이 남아 있을 때만 부른다(research R11).
  const onError = (same: () => boolean, error: unknown, show: () => void) => {
    if (isUnauthenticated(error)) {
      if (same()) onUnauthenticated()
      return
    }
    if (isNoHousehold(error) && same()) onNoHousehold()
    if (mounted.current) show()
  }

  // 매물 조회, 수정, 상태 변경, 삭제의 실패. 404와 409 COMPLEX_NOT_INTEREST는 여기서 끝낸다.
  const onListingError = (same: () => boolean, error: unknown, show: () => void) =>
    onError(same, error, () => {
      if (isNotFound(error)) setGone(true)
      else if (isComplexNotInterest(error)) toComplex()
      else show()
    })

  return { gone, mounted, onError, onListingError }
}
