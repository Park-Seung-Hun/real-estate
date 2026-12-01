// 금액은 만원 단위, 전용면적은 제곱미터(FR-027)
export const formatAmount = (amount: number) => amount.toLocaleString('en-US')

export const formatArea = (area: number) => `${area.toFixed(2)}m2`
