import { useNavigate } from 'react-router'

export function InterestListPage({ onLogout }: { onLogout: () => void }) {
  const navigate = useNavigate()
  return (
    <>
      <h1>관심 단지</h1>
      <button className="button" type="button" onClick={() => navigate('/household')}>
        가족 초대
      </button>
      <button className="button" type="button" onClick={onLogout}>
        로그아웃
      </button>
    </>
  )
}
