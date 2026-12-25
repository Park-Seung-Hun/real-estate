import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: 'tests/e2e',
  // 기본 test-results는 실행 시작 때 비워져 스크립트가 남기는 앱 로그(app.log)가 지워진다
  outputDir: 'test-results/playwright',
  use: {
    viewport: { width: 360, height: 740 },
    baseURL: process.env.E2E_BASE_URL ?? 'http://localhost:8080',
    // 지도 이미지를 가로채지 않는 e2e가 등록 화면을 열어도 브이월드에 요청이 나가지 않게 한다
    launchOptions: { args: ['--host-resolver-rules=MAP api.vworld.kr ~NOTFOUND'] },
  },
})
