import { useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { addAskingPrice, ApiError } from '../api/client'
import type { PriceSource } from '../api/client'
import { seoulToday } from '../format'
import { AskingPriceFields, PRICE_MESSAGES, validatePrice } from './AskingPriceFields'
import type { PriceErrors, PriceField, PriceValues } from './AskingPriceFields'
import type { Handlers } from './useListingErrors'

const SAVE_FAILED = '저장하지 못했습니다. 다시 시도하세요.'

// 열 때마다 새로 마운트해 처음 값으로 시작한다.
export function AskingPriceSheet({
  listingId,
  snapshot,
  onListingError,
  onSaved,
  onClose,
}: {
  listingId: number
  snapshot: Handlers['snapshot']
  onListingError: (same: () => boolean, error: unknown, show: () => void) => void
  onSaved: () => void
  onClose: () => void
}) {
  const [values, setValues] = useState<PriceValues>(() => ({ askingPrice: '', priceSource: '', checkedOn: seoulToday() }))
  const [errors, setErrors] = useState<PriceErrors>({})
  const [failure, setFailure] = useState(false)
  const [saving, setSaving] = useState(false)
  // 응답 전에는 한 번만 보낸다.
  const sending = useRef(false)

  const submit = (event: FormEvent) => {
    event.preventDefault()
    if (sending.current) return
    setFailure(false)
    const invalid = validatePrice(values)
    setErrors(invalid)
    if (Object.keys(invalid).length > 0) return
    sending.current = true
    setSaving(true)
    const same = snapshot()
    addAskingPrice(listingId, {
      askingPrice: Number(values.askingPrice),
      priceSource: values.priceSource as PriceSource,
      checkedOn: values.checkedOn,
    }).then(onSaved, (error) => {
      sending.current = false
      onListingError(same, error, () => {
        setSaving(false)
        const pointer = error instanceof ApiError ? error.pointer : undefined
        const field = (Object.keys(PRICE_MESSAGES) as PriceField[]).find((name) => pointer === `#/${name}`)
        if (field) setErrors({ [field]: PRICE_MESSAGES[field] })
        else setFailure(true)
      })
    })
  }

  return (
    <div className="sheet-backdrop">
      <div className="sheet" role="dialog" aria-modal="true" aria-label="호가 추가">
        <h2>호가 추가</h2>
        <form noValidate onSubmit={submit}>
          <AskingPriceFields
            values={values}
            errors={errors}
            onChange={(field, value) => setValues((previous) => ({ ...previous, [field]: value }))}
          />
          {failure && <p>{SAVE_FAILED}</p>}
          <button className="button" type="submit" disabled={saving}>
            호가 추가
          </button>
          <button className="button" type="button" disabled={saving} onClick={onClose}>
            취소
          </button>
        </form>
      </div>
    </div>
  )
}
