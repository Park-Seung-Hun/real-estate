import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { getNotificationSettings, isNoHousehold, isUnauthenticated, updateNotificationSettings } from '../api/client'
import type { NotificationSettings, VisitAlertLeadHours } from '../api/client'
import type { Handlers } from './useListingErrors'

const TITLE = '알림 설정'
const ADDRESS_NOTE = '알림은 구글 로그인 이메일로 보냅니다'
const UNVERIFIED = '구글에서 검증되지 않은 이메일이라 알림을 보내지 않습니다'
const TRADE_ALERT = '거래 알림'
const TRADE_ALERT_NOTE = '관심 단지에 새 거래나 해제가 신고되면 메일을 보냅니다'
const VISIT_ALERT = '방문 알림'
const VISIT_ALERT_NOTE = '방문 일시가 있는 매물이 있으면 고른 시점에 메일을 보냅니다'
const VISIT_LEAD = '방문 알림 시점'
const VISIT_LEADS: [VisitAlertLeadHours, string][] = [
  [3, '3시간 전'],
  [24, '하루 전'],
  [48, '이틀 전'],
]
const SAVE = '저장'
const SAVED = '저장했습니다.'
const RETRY = '잠시 후 다시 시도해 주세요.'

export function NotificationSettingsPage({ snapshot, onNoHousehold, onUnauthenticated }: Handlers) {
  const navigate = useNavigate()
  // null은 조회 응답 전이거나 조회가 실패한 것이다.
  const [settings, setSettings] = useState<NotificationSettings | null>(null)
  const [saving, setSaving] = useState(false)
  const [saved, setSaved] = useState(false)
  const [failed, setFailed] = useState(false)
  // 입력을 바꾼 횟수. 저장이 진행되는 동안 바꿨다가 되돌린 것도 알아야 한다.
  const changes = useRef(0)

  // 401과 403 NO_HOUSEHOLD는 화면을 떠난 뒤에 와도 같은 로그인 세션이면 처리한다(research R10).
  const onError = (same: () => boolean, error: unknown, show: () => void) => {
    if (isUnauthenticated(error)) return same() && onUnauthenticated()
    if (isNoHousehold(error)) same() && onNoHousehold()
    show()
  }

  useEffect(() => {
    let active = true
    const same = snapshot()
    getNotificationSettings().then(
      (body) => active && setSettings(body),
      (error) => onError(same, error, () => active && setFailed(true)),
    )
    return () => {
      active = false
    }
  }, [])

  const change = (patch: Partial<NotificationSettings>) => {
    changes.current++
    setSaved(false)
    setSettings((now) => now && { ...now, ...patch })
  }

  // 화면을 떠난 뒤의 상태 변경은 React가 버린다.
  const save = ({ tradeAlertOn, visitAlertOn, visitAlertLeadHours }: NotificationSettings) => {
    const same = snapshot()
    const sent = changes.current
    setSaving(true)
    setSaved(false)
    setFailed(false)
    updateNotificationSettings({ tradeAlertOn, visitAlertOn, visitAlertLeadHours }).then(
      () => {
        setSaving(false)
        setSaved(sent === changes.current)
      },
      (error) =>
        onError(same, error, () => {
          setSaving(false)
          setFailed(true)
        }),
    )
  }

  return (
    <>
      <button className="button" type="button" onClick={() => navigate('/')}>
        {'<'}
      </button>
      <h1>{TITLE}</h1>
      {settings && (
        <>
          <p>{ADDRESS_NOTE}</p>
          {!settings.emailVerified && <p>{UNVERIFIED}</p>}
          <label className="check">
            <input
              type="checkbox"
              checked={settings.tradeAlertOn}
              onChange={(e) => change({ tradeAlertOn: e.target.checked })}
            />
            {TRADE_ALERT}
          </label>
          <p>{TRADE_ALERT_NOTE}</p>
          <label className="check">
            <input type="checkbox" checked={settings.visitAlertOn} onChange={(e) => change({ visitAlertOn: e.target.checked })} />
            {VISIT_ALERT}
          </label>
          <p>{VISIT_ALERT_NOTE}</p>
          <fieldset className="leads">
            <legend>{VISIT_LEAD}</legend>
            <div className="row">
              {VISIT_LEADS.map(([hours, text]) => (
                <label className="check" key={hours}>
                  <input
                    type="radio"
                    name="visitAlertLeadHours"
                    checked={settings.visitAlertLeadHours === hours}
                    onChange={() => change({ visitAlertLeadHours: hours })}
                  />
                  {text}
                </label>
              ))}
            </div>
          </fieldset>
          <button className="button" type="button" disabled={saving} onClick={() => save(settings)}>
            {SAVE}
          </button>
        </>
      )}
      {saved && <p role="status">{SAVED}</p>}
      {failed && <p>{RETRY}</p>}
    </>
  )
}
