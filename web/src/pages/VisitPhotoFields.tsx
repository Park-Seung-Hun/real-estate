import { useRef } from 'react'
import type { PickedPhoto } from '../photo'
import { VisitPhoto } from './VisitPhoto'

// 작성 화면의 사진 자리. 저장된 사진 다음에 고른 사진이 이어지고 순서도 이어서 센다(research R9).
export function VisitPhotoFields({
  saved,
  picked,
  disabled,
  notice,
  onPick,
  onRemove,
  onDelete,
}: {
  saved: number[]
  picked: PickedPhoto[]
  disabled: boolean
  notice: string | null
  onPick: (files: File[]) => void
  onRemove: (index: number) => void
  onDelete: (visitPhotoId: number) => void
}) {
  const input = useRef<HTMLInputElement>(null)
  return (
    <>
      <h2>사진</h2>
      <div className="photos">
        {saved.map((id, index) => (
          <div key={id}>
            <VisitPhoto visitPhotoId={id} order={index + 1} />
            <button
              className="button"
              type="button"
              aria-label={`${index + 1}번 사진 삭제`}
              disabled={disabled}
              onClick={() => onDelete(id)}
            >
              삭제
            </button>
          </div>
        ))}
        {picked.map(({ preview }, index) => {
          const name = `${saved.length + index + 1}번 사진`
          return (
            <div key={index}>
              <img className="photo" src={preview} alt={name} />
              <button
                className="button"
                type="button"
                aria-label={`${name} 빼기`}
                disabled={disabled}
                onClick={() => onRemove(index)}
              >
                빼기
              </button>
            </div>
          )
        })}
      </div>
      <button className="button" type="button" disabled={disabled} onClick={() => input.current?.click()}>
        사진 추가
      </button>
      <input
        ref={input}
        type="file"
        hidden
        multiple
        accept="image/jpeg,image/png"
        onChange={(e) => {
          const files = Array.from(e.target.files ?? [])
          // 비워야 같은 파일을 다시 골라도 change가 온다
          e.target.value = ''
          onPick(files)
        }}
      />
      {notice && <p role="alert">{notice}</p>}
    </>
  )
}
