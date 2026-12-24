import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { chromium } from 'playwright'

const config = Object.fromEntries(
  readFileSync(new URL('../../.env.stack', import.meta.url), 'utf8')
    .split(/\r?\n/)
    .filter(line => line.includes('=') && !line.startsWith('#'))
    .map(line => line.split('=')),
)
const port = process.env.WEB_PORT || config.WEB_PORT || '5173'
const browser = await chromium.launch({ channel: process.env.E2E_BROWSER || 'chrome' })
try {
  for (const host of ['127.0.0.1', 'localhost']) {
    const baseURL = 'http://' + host + ':' + port
    const page = await browser.newPage({ baseURL })
    const response = path => page.waitForResponse(res => res.url() === baseURL + '/api/v1' + path)
    await page.goto('/login')
    await page.locator('#login-email').fill(config.ADMIN_BOOTSTRAP_EMAIL)
    await page.locator('#login-password').fill(config.ADMIN_BOOTSTRAP_PASSWORD)
    const [login, summary] = await Promise.all([
      response('/auth/login'),
      response('/dashboard/summary'),
      page.locator('button[type=submit]').click(),
    ])
    assert.equal(login.status(), 200)
    assert.equal(summary.status(), 200)
    assert.equal(typeof (await summary.json()).openTickets, 'number')
    await page.waitForURL('**/dashboard')
    await page.close()
    console.log('Verified browser login and dashboard on', host)
  }
} finally {
  await browser.close()
}
