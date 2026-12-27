export type Me = { displayName: string | null; loginEmail: string; emailVerified: boolean }
export type Member = {
  userId: number
  displayName: string | null
  role: 'owner' | 'member'
  loginEmail: string
  emailVerified: boolean
  me: boolean
}
export type Members = { members: Member[] }

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code?: string,
    readonly pointer?: string,
  ) {
    super(`API ${status} ${code ?? ''}`)
  }
}

// 같은 출처 상대 주소로만 요청한다(credentials 기본값 same-origin). 오류 본문은 Problem Details의 code와 400의 pointer만 읽는다.
// Blob 본문은 사진 업로드뿐이라 그대로 image/jpeg로 보낸다.
async function request(method: string, path: string, body?: unknown): Promise<Response> {
  const photo = body instanceof Blob
  const response = await fetch(path, {
    method,
    headers: body === undefined ? { Accept: 'application/json' } : { Accept: 'application/json', 'Content-Type': photo ? 'image/jpeg' : 'application/json' },
    body: body === undefined ? undefined : photo ? body : JSON.stringify(body),
  })
  if (!response.ok) {
    const problem = await response.json().catch(() => undefined)
    const pointer = response.status === 400 ? problem?.errors?.[0]?.pointer : undefined
    throw new ApiError(response.status, problem?.code, pointer)
  }
  return response
}

export const isUnauthenticated = (error: unknown) => error instanceof ApiError && error.code === 'UNAUTHENTICATED'

export const getMe = async (): Promise<Me> => (await request('GET', '/api/v1/me')).json()

// 001의 표시 이름 수정. 입력값을 그대로 보내고 규칙 검사는 서버가 한다.
export const updateDisplayName = async (displayName: string): Promise<void> => {
  await request('PATCH', '/api/v1/me', { displayName })
}

export const logout = async (): Promise<void> => {
  await request('POST', '/api/v1/logout')
}

export const withdraw = async (): Promise<void> => {
  await request('DELETE', '/api/v1/me')
}

export const isReauthRequired = (error: unknown) => error instanceof ApiError && error.code === 'REAUTH_REQUIRED'

export const isNoHousehold = (error: unknown) => error instanceof ApiError && error.code === 'NO_HOUSEHOLD'

export const isHasHousehold = (error: unknown) => error instanceof ApiError && error.code === 'HAS_HOUSEHOLD'

export const getHousehold = async (): Promise<Members> => (await request('GET', '/api/v1/household')).json()

export const createHousehold = async (): Promise<void> => {
  await request('POST', '/api/v1/household')
}

// 로그인을 거치는 동안 초대 토큰을 두는 탭 저장소 키(research R7)
export const INVITE_TOKEN_KEY = 'inviteToken'

export type Invitation = { id: number; createdAt: string; expiresAt: string; remainingDays: number }
export type CreatedInvitation = { id: number; token: string; createdAt: string; expiresAt: string }

export const errorStatus = (error: unknown) => (error instanceof ApiError ? error.status : undefined)

export const errorCode = (error: unknown) => (error instanceof ApiError ? error.code : undefined)

export const previewInvitation = async (token: string): Promise<{ inviterDisplayName: string | null }> =>
  (await request('POST', '/api/v1/invitations/preview', { token })).json()

export const acceptInvitation = async (token: string): Promise<void> => {
  await request('POST', '/api/v1/invitations/accept', { token })
}

export const listInvitations = async (): Promise<{ invitations: Invitation[] }> =>
  (await request('GET', '/api/v1/household/invitations')).json()

export const createInvitation = async (expiresInDays: number): Promise<CreatedInvitation> =>
  (await request('POST', '/api/v1/household/invitations', { expiresInDays })).json()

export const cancelInvitation = async (id: number): Promise<void> => {
  await request('DELETE', `/api/v1/household/invitations/${id}`)
}

export const removeMember = async (userId: number): Promise<void> => {
  await request('DELETE', `/api/v1/household/members/${userId}`)
}

export const leaveHousehold = async (): Promise<void> => {
  await request('DELETE', '/api/v1/household/membership')
}

export const deleteHousehold = async (): Promise<void> => {
  await request('DELETE', '/api/v1/household')
}

// 004의 형식(specs/004-interest-listings/contracts/openapi.yaml). 금액은 만원, 전용면적은 제곱미터, 방문 일시는 한국 시간이다.
export type ListingStatus = '검토 중' | '보류' | '포기' | '계약'
export type PriceSource = '네이버 부동산' | '호갱노노' | 'KB부동산' | '직방' | '중개사무소' | '기타'

export type LatestTrade = { dealDate: string; exclusiveArea: number; amount: number; canceled: boolean }
export type InterestComplex = { complexId: number; name: string; listingCount: number; latestTrade: LatestTrade | null }
export type ComplexCandidate = { complexId: number; name: string; remainingListingCount: number }
export type ListingSummary = {
  listingId: number
  dong: string
  ho: string | null
  exclusiveArea: number
  status: ListingStatus
}
export type ComplexDetail = {
  complexId: number
  name: string
  address: string
  areas: number[]
  interest: boolean
  listings: ListingSummary[] | null
  remainingListingCount: number
  remainingVisitLogCount: number
}
export type Trade = {
  tradeId: number
  dealDate: string
  floor: number
  exclusiveArea: number
  amount: number
  canceled: boolean
  sameKeyCount: number
}
export type TradePage = { items: Trade[]; nextCursor: string | null }
// 006의 형식(specs/006-asking-price-compare/contracts/openapi.yaml)
export type AskingPriceItem = { askingPriceId: number; amount: number; source: PriceSource; checkedOn: string }
export type RecentTrade = { tradeId: number; dealDate: string; floor: number; amount: number; sameKeyCount: number }
export type AddAskingPrice = { askingPrice: number; priceSource: PriceSource; checkedOn: string }
export type Trend = { from: string; to: string; items: { dealDate: string; amount: number; sameKeyCount: number }[] }

export type Listing = {
  listingId: number
  complexId: number
  complexName: string
  dong: string
  ho: string | null
  exclusiveArea: number
  address: string
  visitAt: string | null
  status: ListingStatus
  version: number
  askingPrice: { amount: number; source: PriceSource; checkedOn: string }
  askingPrices: AskingPriceItem[]
  recentTrades: RecentTrade[]
}
export type CreateListing = {
  complexId: number
  dong: string
  ho?: string | null
  exclusiveArea: number
  address: string
  visitAt?: string | null
  askingPrice: number
  priceSource: PriceSource
  checkedOn: string
}
export type UpdateListing = {
  dong: string
  ho?: string | null
  exclusiveArea: number
  address: string
  visitAt?: string | null
  version: number
}

// 005의 형식(specs/005-map-location/contracts/openapi.yaml). FOUND가 아니면 나머지 값은 null이다.
export type MapLocation = {
  result: 'FOUND' | 'NOT_FOUND' | 'LIMIT_EXCEEDED' | 'UNAVAILABLE'
  lat: number | null
  lng: number | null
  matchedAddress: string | null
  mapKey: string | null
  mapDomain: string | null
}

// 007의 형식(specs/007-visit-log/contracts/openapi.yaml)
export type Checklist = { version: string; items: { checklistItemId: number; label: string }[] }
export type SaveChecklist = { version: string; items: { checklistItemId?: number; label: string }[] }
export type VisitLog = {
  visitLogId: number
  mine: boolean
  authorLeft: boolean
  authorDisplayName: string | null
  visitedOn: string
  score: number | null
  memo: string | null
  checks: { label: string; checked: boolean }[]
  createdAt: string
  updatedAt: string
  visitPhotoIds: number[]
}
export type CreateVisitLog = { visitedOn: string; checkedItemIds: number[]; memo: string | null; score: number | null }
export type UpdateVisitLog = { visitedOn: string; checkedLabels: string[]; memo: string | null; score: number | null }

export const isVisitLogExists = (error: unknown) => errorCode(error) === 'VISIT_LOG_EXISTS'

export const isChecklistModified = (error: unknown) => errorCode(error) === 'CHECKLIST_MODIFIED'

export const isVisitPhotoLimit = (error: unknown) => errorCode(error) === 'VISIT_PHOTO_LIMIT'

export const isListingHasOthersVisitLog = (error: unknown) => errorCode(error) === 'LISTING_HAS_OTHERS_VISIT_LOG'

export const isComplexNotInterest = (error: unknown) => errorCode(error) === 'COMPLEX_NOT_INTEREST'

export const isListingModified = (error: unknown) => errorCode(error) === 'LISTING_MODIFIED'

export const isNotFound = (error: unknown) => errorStatus(error) === 404

export const listInterestComplexes = async (): Promise<{ interestComplexes: InterestComplex[] }> =>
  (await request('GET', '/api/v1/household/interest-complexes')).json()

export const addInterestComplex = async (complexId: number): Promise<void> => {
  await request('PUT', `/api/v1/household/interest-complexes/${complexId}`)
}

export const removeInterestComplex = async (complexId: number): Promise<void> => {
  await request('DELETE', `/api/v1/household/interest-complexes/${complexId}`)
}

export const listComplexCandidates = async (): Promise<{ complexes: ComplexCandidate[] }> =>
  (await request('GET', '/api/v1/complexes')).json()

export const getComplex = async (complexId: number): Promise<ComplexDetail> =>
  (await request('GET', `/api/v1/complexes/${complexId}`)).json()

// cursor는 앞 응답의 nextCursor를 해석하지 않고 그대로 보낸다. 첫 요청에는 보내지 않는다.
export const listTrades = async (
  complexId: number,
  { area, limit, cursor }: { area: number; limit?: number; cursor?: string },
): Promise<TradePage> => {
  const query = new URLSearchParams({ area: String(area) })
  if (limit !== undefined) query.set('limit', String(limit))
  if (cursor !== undefined) query.set('cursor', cursor)
  return (await request('GET', `/api/v1/complexes/${complexId}/trades?${query}`)).json()
}

export const createListing = async (listing: CreateListing): Promise<Omit<Listing, 'recentTrades'>> =>
  (await request('POST', '/api/v1/household/listings', listing)).json()

export const getListing = async (listingId: number): Promise<Listing> =>
  (await request('GET', `/api/v1/household/listings/${listingId}`)).json()

export const updateListing = async (listingId: number, listing: UpdateListing): Promise<void> => {
  await request('PUT', `/api/v1/household/listings/${listingId}`, listing)
}

export const updateListingStatus = async (listingId: number, status: ListingStatus): Promise<void> => {
  await request('PUT', `/api/v1/household/listings/${listingId}/status`, { status })
}

export const deleteListing = async (listingId: number): Promise<void> => {
  await request('DELETE', `/api/v1/household/listings/${listingId}`)
}

export const addAskingPrice = async (listingId: number, price: AddAskingPrice): Promise<void> => {
  await request('POST', `/api/v1/household/listings/${listingId}/asking-prices`, price)
}

export const getTradeTrend = async (complexId: number, area: number): Promise<Trend> => {
  const query = new URLSearchParams({ area: String(area) })
  return (await request('GET', `/api/v1/complexes/${complexId}/trade-trend?${query}`)).json()
}

export const getListingLocation = async (listingId: number): Promise<MapLocation> =>
  (await request('GET', `/api/v1/household/listings/${listingId}/location`)).json()

export const locateAddress = async (address: string): Promise<MapLocation> =>
  (await request('POST', '/api/v1/household/listings/location', { address })).json()

export const getChecklist = async (): Promise<Checklist> =>
  (await request('GET', '/api/v1/household/checklist-items')).json()

export const saveChecklist = async (checklist: SaveChecklist): Promise<Checklist> =>
  (await request('PUT', '/api/v1/household/checklist-items', checklist)).json()

export const listVisitLogs = async (listingId: number): Promise<{ visitLogs: VisitLog[] }> =>
  (await request('GET', `/api/v1/household/listings/${listingId}/visit-logs`)).json()

export const createVisitLog = async (listingId: number, log: CreateVisitLog): Promise<number> =>
  (await (await request('POST', `/api/v1/household/listings/${listingId}/visit-logs`, log)).json()).visitLogId

export const updateVisitLog = async (visitLogId: number, log: UpdateVisitLog): Promise<void> => {
  await request('PUT', `/api/v1/household/visit-logs/${visitLogId}`, log)
}

export const deleteVisitLog = async (visitLogId: number): Promise<void> => {
  await request('DELETE', `/api/v1/household/visit-logs/${visitLogId}`)
}

// 008의 형식(specs/008-visit-photos/contracts/openapi.yaml)
export const uploadVisitPhoto = async (visitLogId: number, photo: Blob): Promise<number> =>
  (await (await request('POST', `/api/v1/household/visit-logs/${visitLogId}/photos`, photo)).json()).visitPhotoId

export const deleteVisitPhoto = async (visitPhotoId: number): Promise<void> => {
  await request('DELETE', `/api/v1/household/visit-photos/${visitPhotoId}`)
}

export const visitPhotoUrl = (visitPhotoId: number) => `/api/v1/household/visit-photos/${visitPhotoId}`
export const visitPhotoThumbnailUrl = (visitPhotoId: number) => `${visitPhotoUrl(visitPhotoId)}/thumbnail`

// 009의 형식에 010이 방문 알림의 두 필드를 더한다(specs/010-visit-alerts/contracts/openapi.yaml)
export type VisitAlertLeadHours = 3 | 24 | 48
export type NotificationSettings = {
  tradeAlertOn: boolean
  visitAlertOn: boolean
  visitAlertLeadHours: VisitAlertLeadHours
  emailVerified: boolean
}

export const getNotificationSettings = async (): Promise<NotificationSettings> =>
  (await request('GET', '/api/v1/me/notification-settings')).json()

export const updateNotificationSettings = async (settings: Omit<NotificationSettings, 'emailVerified'>): Promise<void> => {
  await request('PUT', '/api/v1/me/notification-settings', settings)
}
