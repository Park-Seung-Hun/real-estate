export type PickedPhoto = { blob: Blob; preview: string }

const MAX_SIDE = 2048

// 고른 파일을 회전을 반영해 긴 변 2,048 이하의 JPEG로 바꾼다(research R4). 읽거나 바꾸지 못하면 null이다.
// 미리보기는 CSP의 img-src가 허용하는 data: 주소다(research R9).
export async function toPhoto(file: File): Promise<PickedPhoto | null> {
  let image: ImageBitmap | undefined
  try {
    image = await createImageBitmap(file, { imageOrientation: 'from-image' })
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
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.85))
    if (!blob) return null
    const preview = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(reader.result as string)
      reader.onerror = () => reject(reader.error)
      reader.readAsDataURL(blob)
    })
    return { blob, preview }
  } catch {
    return null
  } finally {
    image?.close()
  }
}
