import { useState } from 'react'
import { visitPhotoThumbnailUrl, visitPhotoUrl } from '../api/client'

// 저장된 사진 하나. 누르면 새 탭에 크게 보인다. 불러오지 못하면 다시 시도하지 않는다(research R9, R10).
export function VisitPhoto({ visitPhotoId, order }: { visitPhotoId: number; order: number }) {
  const [broken, setBroken] = useState(false)
  if (broken) return <p className="photo">사진을 불러오지 못했습니다.</p>
  const url = visitPhotoUrl(visitPhotoId)
  return (
    <a href={url} target="_blank" rel="noopener">
      <img className="photo" src={visitPhotoThumbnailUrl(visitPhotoId)} alt={`${order}번 사진`} loading="lazy" onError={() => setBroken(true)} />
    </a>
  )
}
