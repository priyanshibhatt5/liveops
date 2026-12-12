import { test, expect } from '@playwright/test';

const BACKEND_URL = process.env.PLAYWRIGHT_BACKEND_URL || 'http://127.0.0.1:8080';
const SHOPFLOW_URL = process.env.PLAYWRIGHT_SHOPFLOW_URL || 'http://127.0.0.1:8095';

test.describe('LiveOps Closed-Loop Critical Browser Workflows', () => {
  test('registration, login, app/service setup, alerts/incidents, room chat, remediation approval, regression, and deployment risk', async ({
    page,
    request,
  }) => {
    const uniq = Date.now();
    const ownerEmail = `pw-owner-${uniq}@liveops.test`;
    const engineerEmail = `pw-eng-${uniq}@liveops.test`;
    const password = 'Password123!';
    const orgName = `Playwright SRE ${uniq}`;

    const uncaughtErrors: string[] = [];
    const server5xx: string[] = [];
    page.on('pageerror', (err) => uncaughtErrors.push(err.message));
    page.on('response', (res) => {
      if (res.status() >= 500) {
        server5xx.push(`${res.status()} ${res.url()}`);
      }
    });

    // Clean any leftover ShopFlow fault state before starting
    await request.post(`${SHOPFLOW_URL}/faults/reset`);

    // 1. Registration & Sign-In flow
    await page.goto('/');
    await page.locator('#orgName').fill(orgName);
    await page.locator('#fullName').fill('Nina Patel');
    await page.locator('#workEmail').fill(ownerEmail);
    await page.locator('#password').fill(password);
    await page.getByRole('button', { name: /Create Organization & Continue/i }).click();

    await expect(page.getByText(`Welcome to ${orgName}`)).toBeVisible();
    await page.getByRole('button', { name: /Skip to Dashboard/i }).click();
    await expect(page.locator('.side-nav')).toBeVisible();

    // Verify logout and real login round-trip
    await page.getByRole('button', { name: 'Sign out' }).click();
    await page.getByRole('button', { name: 'Sign In' }).click();
    await page.locator('#workEmail').fill(ownerEmail);
    await page.locator('#password').fill(password);
    await page.getByRole('button', { name: /Sign In to LiveOps/i }).click();
    await expect(page.locator('.side-nav')).toBeVisible();

    // 2. Application registration + API key issuance & Service registration
    await page.locator('.side-nav').getByRole('button', { name: /Applications/i }).click();
    await page.getByRole('button', { name: /Register Application/i }).click();
    await page.getByPlaceholder('Application name (e.g. ShopFlow)').fill('ShopFlow');
    await page.getByPlaceholder('Git repository URL (optional)').fill('https://github.com/shopflow/payment-service');
    await page.getByRole('button', { name: 'Create Application' }).click();
    await expect(page.locator('.item-card', { hasText: 'ShopFlow' }).first()).toBeVisible();

    await page.getByPlaceholder('Key label (e.g. shopflow-agent)').fill('pw-shipper-key');
    await page.getByRole('button', { name: /Issue X-LiveOps-Key/i }).click();
    await expect(page.getByText(/Save this key now/i)).toBeVisible();
    const rawKey = (
      await page.locator('.mono', { hasText: 'lo_live_' }).first().innerText()
    ).trim();
    expect(rawKey.startsWith('lo_live_')).toBeTruthy();

    await page.locator('.side-nav').getByRole('button', { name: /Services/i }).click();
    await page.getByRole('button', { name: /Register Service/i }).click();
    await page.getByPlaceholder('Service name (e.g. payment-service)').fill('payment-service');
    await page
      .getByPlaceholder('Health URL')
      .fill(`${SHOPFLOW_URL}/components/payment-service/health`);
    await page.getByPlaceholder('GitHub repo (owner/repo)').fill('shopflow/payment-service');
    await page.getByRole('button', { name: 'Save Service' }).click();
    await expect(page.getByText('payment-service').first()).toBeVisible();

    // Fetch exact owner token & service details from authenticated browser context for real webhook/RBAC setup
    const token = await page.evaluate(() => localStorage.getItem('liveops_token') || '');
    expect(token.length).toBeGreaterThan(20);
    const svcListRes = await request.get(`${BACKEND_URL}/api/v1/services`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    expect(svcListRes.ok()).toBeTruthy();
    const svcList = await svcListRes.json();
    const paymentSvc = svcList.find((s: { name: string }) => s.name === 'payment-service');
    expect(paymentSvc).toBeTruthy();

    // 3. Real Alertmanager webhook -> Alert feed -> Incident creation & acknowledgement
    const amWebhook = await request.post(
      `${BACKEND_URL}/api/v1/webhooks/alertmanager/${paymentSvc.serviceKey}`,
      {
        headers: { 'X-LiveOps-Key': rawKey },
        data: {
          receiver: 'shopflow-pw',
          status: 'firing',
          version: '4',
          alerts: [
            {
              status: 'firing',
              labels: {
                alertname: 'ShopFlowPaymentGatewayTimeout',
                severity: 'critical',
              },
              annotations: {
                summary: 'Payment gateway timeout exhausting DB pool',
                description: 'Checkout upstream exceeded timeout threshold during payment retries',
              },
              startsAt: new Date().toISOString(),
              fingerprint: `pw-pay-timeout-${uniq}`,
            },
          ],
        },
      }
    );
    expect(amWebhook.ok()).toBeTruthy();

    await page.locator('.side-nav').getByRole('button', { name: /Alerts/i }).click();
    await page.getByRole('button', { name: /Refresh/i }).click();
    await expect(page.getByText('ShopFlowPaymentGatewayTimeout').first()).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Incident List/i }).click();
    await page.getByRole('button', { name: 'Acknowledge' }).click();
    await expect(page.locator('.badge', { hasText: 'ACKNOWLEDGED' }).first()).toBeVisible();

    // 4. Live Incident Room & WebSocket collaboration
    await page.locator('.side-nav').getByRole('button', { name: /Live Incident Room/i }).click();
    await expect(page.getByText('Active Responders in Room')).toBeVisible();
    await page
      .getByPlaceholder('Shared investigation summary, hypotheses, and rollback checklist...')
      .fill('Verified downstream gateway timeouts and retry saturation.');
    await page.getByRole('button', { name: 'Save Shared Notes' }).click();
    await page
      .getByPlaceholder('Send live update to war room...')
      .fill('Playwright responder online checking payment retries');
    await page.getByRole('button', { name: /^Send$/ }).click();
    await expect(
      page.getByText('Playwright responder online checking payment retries')
    ).toBeVisible();

    // 5. Safe Remediation Approval Workflow (Engineer requests -> Owner approves & executes in UI)
    const engCreate = await request.post(`${BACKEND_URL}/api/v1/organizations/current/members`, {
      headers: { Authorization: `Bearer ${token}` },
      data: {
        fullName: 'Dev Engineer',
        email: engineerEmail,
        password,
        role: 'ENGINEER',
      },
    });
    expect(engCreate.ok()).toBeTruthy();

    const engLogin = await request.post(`${BACKEND_URL}/api/v1/auth/login`, {
      data: { email: engineerEmail, password },
    });
    const engToken = (await engLogin.json()).token;

    const incListRes = await request.get(`${BACKEND_URL}/api/v1/incidents`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    const incList = await incListRes.json();
    const activeInc = incList[0];

    await request.post(`${SHOPFLOW_URL}/faults/inject`, {
      data: { payment_timeout: true },
    });

    const remReq = await request.post(`${BACKEND_URL}/api/v1/remediation/executions`, {
      headers: { Authorization: `Bearer ${engToken}` },
      data: {
        incidentId: activeInc.id,
        serviceId: paymentSvc.id,
        actionType: 'RESTART_DEMO_SERVICE',
        targetComponent: 'payment-service',
        targetBaseUrl: SHOPFLOW_URL,
        inputParameters: { drainSeconds: 1 },
        timeoutSeconds: 30,
        maxRetries: 1,
        executeImmediatelyIfApproved: false,
      },
    });
    expect(remReq.ok()).toBeTruthy();

    await page.locator('.side-nav').getByRole('button', { name: /Remediation & Runbooks/i }).click();
    await expect(page.locator('.badge', { hasText: 'PENDING_APPROVAL' }).first()).toBeVisible();
    await page.getByRole('button', { name: /Approve & Execute/i }).click();
    await expect(page.getByText('Health Recovery: VERIFIED')).toBeVisible({ timeout: 25_000 });

    // 6. Resolve incident -> Incident-to-Regression generation, approval & isolated execution
    await page.locator('.side-nav').getByRole('button', { name: /Incident List/i }).click();
    await page.getByRole('button', { name: /^Resolve$/ }).click();
    await expect(page.locator('.badge', { hasText: 'RESOLVED' }).first()).toBeVisible();
    await page.getByRole('button', { name: /Generate Regression Scenario/i }).click();

    await expect(page.getByRole('button', { name: /Approve Scenario for Execution/i })).toBeVisible();
    await page.getByRole('button', { name: /Approve Scenario for Execution/i }).click();
    await page
      .getByPlaceholder('Optional isolated staging base URL override (e.g. http://127.0.0.1:8095)')
      .fill(SHOPFLOW_URL);
    await page.getByRole('button', { name: /Execute Isolated Experiment/i }).click();
    await expect(page.locator('.badge', { hasText: 'VERIFIED' }).first()).toBeVisible({
      timeout: 30_000,
    });
    await expect(page.getByText('Outcome: PASSED', { exact: true }).first()).toBeVisible();

    // 7. Failure-Aware Deployment Risk Assessment in Staging
    await page.locator('.side-nav').getByRole('button', { name: /Deployment Risk/i }).click();
    await page.getByRole('button', { name: /Analyze PR \/ Release/i }).click();
    await page.getByPlaceholder('e.g. http://127.0.0.1:8095').fill(SHOPFLOW_URL);
    await page.getByRole('button', { name: /Run Failure-Aware Deployment Intelligence/i }).click();
    await expect(page.getByText(/Evaluated release \((PASS|WARNING|BLOCK)\)/i)).toBeVisible({
      timeout: 30_000,
    });
    await expect(page.getByText(/1 executed/i)).toBeVisible();

    // 8. Verify remaining operational routes & real API data across workspace
    await page.locator('.side-nav').getByRole('button', { name: /Metrics & Health/i }).click();
    await expect(page.getByText('Historical Metric Charts & Filters')).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Service Topology/i }).click();
    await expect(page.getByText(/Service Dependency Topology/i)).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Historical Incidents/i }).click();
    await expect(page.getByText('ShopFlowPaymentGatewayTimeout').first()).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Intelligence Centre/i }).click();
    await expect(page.getByText(/Model Registry/i)).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Reliability Analytics/i }).click();
    await expect(page.getByText(/Reliability Analytics Center/i)).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Organization Settings/i }).click();
    await expect(page.getByText('Organization Settings').first()).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Teams & Users/i }).click();
    await expect(page.getByText(engineerEmail)).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Audit Logs/i }).click();
    await expect(page.getByText(/Immutable Security & Operations Audit Logs/i)).toBeVisible();

    await page.locator('.side-nav').getByRole('button', { name: /Main Dashboard/i }).click();
    await page.getByRole('button', { name: '14 days' }).click();
    await page.getByRole('button', { name: '7 days' }).click();
    await expect(page.locator('.bento-top')).toBeVisible();

    expect(uncaughtErrors).toEqual([]);
    expect(server5xx).toEqual([]);
  });
});
