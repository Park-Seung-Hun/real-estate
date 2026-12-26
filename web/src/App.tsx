import { useEffect, useRef, useState } from 'react'
import { BrowserRouter, Route, Routes, useLocation, useNavigate, useParams } from 'react-router'
import {
  createHousehold,
  getHousehold,
  getMe,
  INVITE_TOKEN_KEY,
  isHasHousehold,
  isNoHousehold,
  isUnauthenticated,
  logout,
} from './api/client'
import type { Member } from './api/client'
import { ComplexDetailPage } from './pages/ComplexDetailPage'
import { DeleteHouseholdPage } from './pages/DeleteHouseholdPage'
import { LeaveHouseholdPage } from './pages/LeaveHouseholdPage'
import { ListingDetailPage } from './pages/ListingDetailPage'
import { ListingFormPage } from './pages/ListingFormPage'
import { LoginFailedPage } from './pages/LoginFailedPage'
import { FamilyPage } from './pages/FamilyPage'
import { InterestListPage } from './pages/InterestListPage'
import { InvitePage } from './pages/InvitePage'
import { LoginPage } from './pages/LoginPage'
import { NoHouseholdPage } from './pages/NoHouseholdPage'
import { NotificationSettingsPage } from './pages/NotificationSettingsPage'
import { ReauthFailedPage } from './pages/ReauthFailedPage'
import { RetryPage } from './pages/RetryPage'
import { VisitLogFormPage } from './pages/VisitLogFormPage'
import { WithdrawPage } from './pages/WithdrawPage'
import './styles/app.css'

type Session = 'loading' | 'anonymous' | 'noHousehold' | 'household' | 'error'

// /invite#토큰이면 토큰을 탭 저장소로 옮기고 주소에서 # 뒤를 지운다(research R7). 옮겼으면 true.
function stashInviteToken() {
  const { pathname, hash, search } = window.location
  const path = pathname.replace(/(.)\/$/, '$1')
  if (path !== '/invite' || hash.length <= 1) return false
  sessionStorage.setItem(INVITE_TOKEN_KEY, hash.slice(1))
  window.history.replaceState(window.history.state, '', path + search)
  return true
}

export function App() {
  // 라우터가 그리기 전에 한 번, 로그인 상태와 관계없이 처리한다.
  useState(stashInviteToken)
  return (
    <BrowserRouter>
      <Shell />
    </BrowserRouter>
  )
}

// 주소의 단지 번호가 바뀌면 key가 바뀌어 화면 상태가 새로 시작한다.
function ComplexDetailRoute(props: Omit<Parameters<typeof ComplexDetailPage>[0], 'complexId'>) {
  const { complexId } = useParams()
  return <ComplexDetailPage key={complexId} complexId={Number(complexId)} {...props} />
}

function ListingFormRoute(props: Omit<Parameters<typeof ListingFormPage>[0], 'complexId'>) {
  const { complexId } = useParams()
  return <ListingFormPage key={complexId} complexId={Number(complexId)} {...props} />
}

function ListingDetailRoute(props: Omit<Parameters<typeof ListingDetailPage>[0], 'complexId' | 'listingId'>) {
  const { complexId, listingId } = useParams()
  return (
    <ListingDetailPage
      key={`${complexId}/${listingId}`}
      complexId={Number(complexId)}
      listingId={Number(listingId)}
      {...props}
    />
  )
}

function ListingEditRoute(props: Omit<Parameters<typeof ListingFormPage>[0], 'complexId' | 'listingId'>) {
  const { complexId, listingId } = useParams()
  return (
    <ListingFormPage
      key={`${complexId}/${listingId}`}
      complexId={Number(complexId)}
      listingId={Number(listingId)}
      {...props}
    />
  )
}

function VisitLogNewRoute(props: Omit<Parameters<typeof VisitLogFormPage>[0], 'complexId' | 'listingId'>) {
  const { complexId, listingId } = useParams()
  return (
    <VisitLogFormPage
      key={`${complexId}/${listingId}`}
      complexId={Number(complexId)}
      listingId={Number(listingId)}
      {...props}
    />
  )
}

function VisitLogEditRoute(props: Omit<Parameters<typeof VisitLogFormPage>[0], 'complexId' | 'listingId' | 'visitLogId'>) {
  const { complexId, listingId, visitLogId } = useParams()
  return (
    <VisitLogFormPage
      key={`${complexId}/${listingId}/${visitLogId}`}
      complexId={Number(complexId)}
      listingId={Number(listingId)}
      visitLogId={Number(visitLogId)}
      {...props}
    />
  )
}

function Shell() {
  const navigate = useNavigate()
  const [session, setSession] = useState<Session>('loading')
  const [members, setMembers] = useState<Member[]>([])

  const [attempt, setAttempt] = useState(0)
  // 같은 문서에서 /invite#새토큰을 다시 열면(hashchange) 초대 확인 화면을 새 토큰으로 다시 시작한다.
  const [inviteKey, setInviteKey] = useState(0)

  useEffect(() => {
    const onHashChange = () => stashInviteToken() && setInviteKey((n) => n + 1)
    window.addEventListener('hashchange', onHashChange)
    return () => window.removeEventListener('hashchange', onHashChange)
  }, [])

  // 로그인 세대. 로그인 화면으로 바꾸는 자리만 올린다. 그 전에 보낸 요청의 응답은 앱 상태를 바꾸지 못하고,
  // 가구 상태가 바뀌어도 그대로라 같은 로그인 세션의 늦은 401은 언제 와도 로그인 화면으로 보낸다.
  const generation = useRef(0)
  const snapshot = () => {
    const started = generation.current
    return () => started === generation.current
  }

  const goAnonymous = () => {
    generation.current++
    setSession('anonymous')
  }

  // 가구 상태는 목록 조회의 응답으로만 정하고, 가장 나중에 보낸 목록 요청의 응답만 반영한다. 다른 요청의 204, 403, 404는
  // 목록을 다시 읽으라는 신호일 뿐이라, 늦게 온 옛 응답이 새 가구 화면이나 로그인 화면을 덮지 못한다.
  // 첫 조회의 403은 경로를 그대로 둔다(가구 없는 사람이 /withdraw를 새로 열 수 있게). 그 뒤의 403만 /로 보낸다(FR-019).
  const listSeq = useRef(0)
  const loadHousehold = (first = false) => {
    const mine = ++listSeq.current
    const same = snapshot()
    const current = () => mine === listSeq.current && same()
    return getHousehold().then(
      (list) => {
        if (!current()) return
        setMembers(list.members)
        setSession('household')
      },
      (error) => {
        // 401은 순번과 관계없이 같은 로그인 세션이면 로그인 화면으로 보낸다. 순번은 가구 상태를 정하는 응답에만 쓴다.
        if (isUnauthenticated(error)) same() && goAnonymous()
        else if (!current()) return
        else if (isNoHousehold(error)) {
          setSession('noHousehold')
          if (!first) navigate('/')
        } else setSession('error')
      },
    )
  }
  const reload = () => loadHousehold()

  // 가족 초대, 가구 삭제, 가구 나가기 화면을 화면 안 이동으로 열면 목록을 다시 읽는다(004/FR-029). 경로가 같은 방문
  // 기록 사이의 이동도 있어 location.key로 이동을 안다. 처음 연 기록은 ref의 처음 값이라 건너뛴다(첫 조회와 겹치지
  // 않는다). 실제로 보인 확인 화면(삭제는 owner, 나가기는 member)에서 가족 초대로 돌아올 때는 읽지 않는다. 확인 화면을
  // 열 때 이미 읽었고, 보낸 삭제나 나가기 요청의 늦은 응답이 화면을 정하게 두기 위해서다.
  const { pathname, key } = useLocation()
  const last = useRef({ pathname, key })
  useEffect(() => {
    if (last.current.key === key) return
    const from = last.current.pathname
    last.current = { pathname, key }
    const role = members.find((m) => m.me)?.role
    const confirmShown =
      (role === 'owner' && /^\/household\/delete\/?$/.test(from)) ||
      (role === 'member' && /^\/household\/leave\/?$/.test(from))
    if (confirmShown && /^\/household\/?$/.test(pathname)) return
    if (session === 'household' && /^\/household(\/(delete|leave))?\/?$/.test(pathname)) reload()
  }, [key])

  // 첫 화면으로 옮겨 목록을 다시 읽는다. 다시 읽는 동안은 확인 중으로 두어, 지운 가구의 옛 목록과 버튼이 잠깐 다시
  // 그려지지 않게 한다. 이미 첫 화면이면 확인 중으로 두지 않는다.
  // 늦은 콜백에서도 불리므로 렌더 때 값이 아니라 부르는 순간의 주소를 읽는다.
  const openFirstScreen = () => {
    if (window.location.pathname !== '/') setSession('loading')
    navigate('/')
    loadHousehold()
  }

  // 가구 삭제, 나가기, 화면을 떠난 뒤 온 들어가기 성공 뒤의 신호(US1-2). 가족 초대 화면은 002 첫 화면의 내용이라,
  // 거기서 받은 늦은 신호는 화면을 옮기지 않고 목록만 다시 읽어 방금 만든 링크와 입력값을 남긴다.
  const goHome = () => {
    if (window.location.pathname === '/household') reload()
    else openFirstScreen()
  }

  useEffect(() => {
    let active = true
    getMe().then(
      () => {
        if (active) loadHousehold(true)
      },
      (error) => active && (isUnauthenticated(error) ? goAnonymous() : setSession('error')),
    )
    return () => {
      active = false
    }
  }, [attempt])

  const retry = () => {
    setSession('loading')
    setAttempt((n) => n + 1)
  }

  const onUnauthenticated = goAnonymous

  // 401이면 로그인 화면, 그 밖의 오류는 지금 화면을 그대로 둔다.
  const onLogout = () =>
    logout().then(
      goAnonymous,
      (error) => isUnauthenticated(error) && goAnonymous(),
    )

  // 409 HAS_HOUSEHOLD는 다른 탭에서 이미 만든 것이므로 만든 것과 같이 첫 화면에서 목록을 다시 읽는다.
  // 가구 없음 화면은 /household 주소에서도 보이므로, 만든 뒤에는 늘 첫 화면인 관심 단지 목록을 연다(FR-001).
  const onCreate = () => {
    const same = snapshot()
    createHousehold().then(
      () => same() && openFirstScreen(),
      (error) => {
        if (!same()) return
        if (isHasHousehold(error)) openFirstScreen()
        else if (isUnauthenticated(error)) goAnonymous()
        else setSession('error')
      },
    )
  }

  const home =
    session === 'household' ? (
      <InterestListPage
        snapshot={snapshot}
        onNoHousehold={goHome}
        onUnauthenticated={onUnauthenticated}
        onLogout={onLogout}
      />
    ) : session === 'noHousehold' ? (
      <NoHouseholdPage onCreate={onCreate} onLogout={onLogout} />
    ) : session === 'anonymous' ? (
      <LoginPage />
    ) : session === 'error' ? (
      <RetryPage onRetry={retry} />
    ) : null

  // 들어가기가 성공하면 /로 가서 내 정보와 목록을 다시 읽는다.
  const onJoined = () => {
    retry()
    navigate('/')
  }

  const loggedIn = session === 'household' || session === 'noHousehold'

  return (
    <main className="page">
      <Routes>
        <Route path="/login-failed" element={<LoginFailedPage />} />
        <Route path="/reauth-failed" element={<ReauthFailedPage />} />
        <Route path="/withdraw" element={loggedIn ? <WithdrawPage onGone={goAnonymous} /> : home} />
        <Route
          path="/invite"
          element={
            loggedIn ? (
              <InvitePage
                key={inviteKey}
                snapshot={snapshot}
                onJoined={onJoined}
                onJoinedAway={goHome}
                onUnauthenticated={onUnauthenticated}
              />
            ) : (
              home
            )
          }
        />
        <Route
          path="/household"
          element={
            session === 'household' ? (
              <FamilyPage
                members={members}
                snapshot={snapshot}
                onReload={reload}
                onUnauthenticated={onUnauthenticated}
              />
            ) : (
              home
            )
          }
        />
        <Route
          path="/household/leave"
          element={
            session === 'household' && members.some((m) => m.me && m.role === 'member') ? (
              <LeaveHouseholdPage snapshot={snapshot} onLeft={goHome} onUnauthenticated={onUnauthenticated} />
            ) : (
              home
            )
          }
        />
        <Route
          path="/household/delete"
          element={
            session === 'household' && members.some((m) => m.me && m.role === 'owner') ? (
              <DeleteHouseholdPage
                memberCount={members.length}
                snapshot={snapshot}
                onDeleted={goHome}
                onUnauthenticated={onUnauthenticated}
              />
            ) : (
              home
            )
          }
        />
        <Route
          path="/notification-settings"
          element={
            session === 'household' ? (
              <NotificationSettingsPage snapshot={snapshot} onNoHousehold={goHome} onUnauthenticated={onUnauthenticated} />
            ) : (
              home
            )
          }
        />
        <Route
          path="/complexes/:complexId"
          element={
            session === 'household' ? (
              <ComplexDetailRoute snapshot={snapshot} onNoHousehold={goHome} onUnauthenticated={onUnauthenticated} />
            ) : (
              home
            )
          }
        />
        <Route
          path="/complexes/:complexId/listings/new"
          element={
            session === 'household' ? (
              <ListingFormRoute snapshot={snapshot} onNoHousehold={goHome} onUnauthenticated={onUnauthenticated} />
            ) : (
              home
            )
          }
        />
        <Route
          path="/complexes/:complexId/listings/:listingId"
          element={
            session === 'household' ? (
              <ListingDetailRoute snapshot={snapshot} onNoHousehold={goHome} onUnauthenticated={onUnauthenticated} />
            ) : (
              home
            )
          }
        />
        <Route
          path="/complexes/:complexId/listings/:listingId/edit"
          element={
            session === 'household' ? (
              <ListingEditRoute snapshot={snapshot} onNoHousehold={goHome} onUnauthenticated={onUnauthenticated} />
            ) : (
              home
            )
          }
        />
        <Route
          path="/complexes/:complexId/listings/:listingId/visit-logs/new"
          element={
            session === 'household' ? (
              <VisitLogNewRoute
                myName={members.find((m) => m.me)?.displayName ?? null}
                snapshot={snapshot}
                onNoHousehold={goHome}
                onUnauthenticated={onUnauthenticated}
              />
            ) : (
              home
            )
          }
        />
        <Route
          path="/complexes/:complexId/listings/:listingId/visit-logs/:visitLogId/edit"
          element={
            session === 'household' ? (
              <VisitLogEditRoute
                myName={members.find((m) => m.me)?.displayName ?? null}
                snapshot={snapshot}
                onNoHousehold={goHome}
                onUnauthenticated={onUnauthenticated}
              />
            ) : (
              home
            )
          }
        />
        <Route path="*" element={home} />
      </Routes>
    </main>
  )
}
