import { defineConfig } from '@playwright/test';

const isCi = Boolean(process.env.CI);
const skipWebServer = process.env.PW_SKIP_WEBSERVER === 'true';

export default defineConfig({
  testDir: './e2e',
  timeout: 90_000,
  expect: {
    timeout: 15_000,
  },
  fullyParallel: false,
  workers: 1,
  retries: isCi ? 1 : 0,
  reporter: [['list']],
  use: {
    baseURL: process.env.PLAYWRIGHT_BASE_URL || 'http://127.0.0.1:5173',
    headless: true,
    channel: isCi ? undefined : 'chrome',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  webServer: skipWebServer
    ? undefined
    : [
        {
          command: 'python -m uvicorn app.main:app --host 127.0.0.1 --port 8095',
          cwd: '../shopflow',
          url: 'http://127.0.0.1:8095/health',
          timeout: 45_000,
          reuseExistingServer: !isCi,
        },
        {
          command:
            process.platform === 'win32'
              ? 'cmd /c mvnw.cmd spring-boot:run -o'
              : './mvnw spring-boot:run',
          cwd: '../backend',
          url: 'http://127.0.0.1:8080/actuator/health',
          timeout: 150_000,
          reuseExistingServer: !isCi,
          env: {
            ...process.env,
            JAVA_TOOL_OPTIONS: process.env.JAVA_TOOL_OPTIONS || '-Xms128m -Xmx512m',
          },
        },
        {
          command: 'npm run dev -- --host 127.0.0.1 --port 5173',
          cwd: '.',
          url: 'http://127.0.0.1:5173',
          timeout: 45_000,
          reuseExistingServer: !isCi,
        },
      ],
});
