export type PickedPhoto = { blob: Blob; preview: string }

const MAX_SIDE = 2048
// 서버가 받는 축소본의 긴 변 상한과 같은 값이다.
const THUMBNAIL_MAX_SIDE = 384

const toJpeg = (canvas: HTMLCanvasElement) =>
  new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.85))

// 실패하면 null이다. 축소본의 실패가 사진까지 못 쓰게 만들지 않도록 따로 감싼다(011 research R7).
async function toThumbnail(photo: HTMLCanvasElement): Promise<Blob | null> {
  try {
    const scale = Math.min(1, THUMBNAIL_MAX_SIDE / Math.max(photo.width, photo.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(photo.width * scale))
    canvas.height = Math.max(1, Math.round(photo.height * scale))
    const context = canvas.getContext('2d')
    if (!context) return null
    context.imageSmoothingQuality = 'high'
    context.drawImage(photo, 0, 0, canvas.width, canvas.height)
    return await toJpeg(canvas)
  } catch {
    return null
  }
}

// 고른 파일을 회전을 반영해 긴 변 2,048 이하의 JPEG로 바꾼다(research R4). 읽거나 바꾸지 못하면 null이다.
// blob은 그 JPEG 뒤에 축소본 JPEG를 이어 붙인 것이고, 축소본을 만들지 못하면 사진만이다(011 research R5).
// 미리보기는 CSP의 img-src가 허용하는 data: 주소다(research R9).
export async function toPhoto(file: File): Promise<PickedPhoto | null> {
  let image: ImageBitmap | undefined
  try {
    image = await createImageBitmap(file)
    const scale = Math.min(1, MAX_SIDE / Math.max(image.width, image.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(image.width * scale))
    canvas.height = Math.max(1, Math.round(image.height * scale))
    const context = canvas.getContext('2d')
    if (!context) return null
    // JPEG에는 투명이 없어 흰 바탕을 먼저 채운다.
    context.fillStyle = '#fff'
    context.fillRect(0, 0, canvas.width, canvas.height)
    context.drawImage(image, 0, 0, canvas.width, canvas.height)
    const blob = await toJpeg(canvas)
    if (!blob) return null
    const thumbnail = await toThumbnail(canvas)
    const preview = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(reader.result as string)
      reader.onerror = () => reject(reader.error)
      reader.readAsDataURL(blob)
    })
    return { blob: thumbnail ? new Blob([blob, thumbnail], { type: 'image/jpeg' }) : blob, preview }
  } catch {
    return null
  } finally {
    image?.close()
  }
}
