// 금액은 만원 단위, 전용면적은 제곱미터(FR-027)
export const formatAmount = (amount: number) => amount.toLocaleString('en-US')

export const formatArea = (area: number) => `${area.toFixed(2)}m2`

// 휴대폰의 시간대와 관계없이 Asia/Seoul 날짜(YYYY-MM-DD)
export const seoulToday = () =>
  new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' })
    .format(new Date())
    .replace(/^(\d+)\/(\d+)\/(\d+)$/, '$3-$1-$2')

// 서버의 Strings.strip과 같은 글자를 지운다(자바스크립트 공백에는 U+001C~U+001F가 없다).
export const strip = (text: string) => text.replace(/^[\s\u001c-\u001f]+|[\s\u001c-\u001f]+$/g, '')
export const textLength = (text: string) => [...strip(text)].length
