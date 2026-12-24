import { chromium } from 'playwright'
import { readFileSync } from 'node:fs'
import assert from 'node:assert/strict'

const envFile = process.env.E2E_POSTMAN_FILE || '../postman/local.postman_environment.json'
const env = JSON.parse(readFileSync(envFile, 'utf8').replace(/^\uFEFF/, ''))
const data = Object.fromEntries(env.values.map(({ key, value }) => [key, value]))
assert.ok(process.env.E2E_CATEGORY_CODE, 'Use run_gateway.py --browser to provision isolated storage')
const browser = await chromium.launch({ channel: process.env.E2E_BROWSER || 'chrome' })
const baseURL = 'http://localhost:5173'
const errors = []
async function login(role) {
  const page = await browser.newPage({ baseURL })
  page.setDefaultTimeout(12000)
  page.on('pageerror', error => errors.push(error.name))
  page.on('response', res => {
    const { pathname, origin } = new URL(res.url())
    if (pathname.startsWith('/api/') && (!res.ok() || origin !== baseURL)) {
      errors.push([pathname, res.status()])
    }
  })
  await page.goto('/login')
  await page.locator('#login-email').fill(data[role + 'Email'])
  await page.locator('#login-password').fill(data[role + 'Password'])
  const [dashboard] = await Promise.all([
    expectResponse(page, 'GET', '/dashboard/summary'),
    page.locator('button[type=submit]').click(),
  ])
  assert.equal(typeof (await dashboard.json()).openTickets, 'number')
  await page.waitForURL('**/dashboard')
  return page
}

function expectResponse(page, method, path, status = 200) {
  return page.waitForResponse(response =>
    response.request().method() === method && new URL(response.url()).pathname === '/api/v1' + path
  ).then(response => {
    assert.equal(response.status(), status, method + ' ' + path)
    return response
  })
}

function button(page, name) {
  return page.getByRole('button', { name, exact: true })
}

async function action(page, label, path, fill, status = 200) {
  await button(page, label).click()
  const dialog = page.getByRole('dialog')
  await dialog.waitFor()
  if (fill) await fill(dialog)
  const [response] = await Promise.all([
    expectResponse(page, 'POST', path, status),
    dialog.locator('button[type=submit]').click(),
  ])
  await dialog.waitFor({ state: 'hidden' })
  return response.json()
}

async function verifyInbox(page) {
  const [list] = await Promise.all([
    expectResponse(page, 'GET', '/notifications'),
    button(page, 'Thông báo (1 chưa đọc)').click(),
  ])
  const inbox = await list.json()
  assert.equal(inbox.totalElements, 1)
  const [item] = inbox.content
  assert.equal(item.eventKey, process.env.E2E_CATEGORY_CODE)
  assert.equal(item.read, false)
  const [changed, count] = await Promise.all([
    expectResponse(page, 'PATCH', '/notifications/' + item.id + '/read'),
    expectResponse(page, 'GET', '/notifications/unread-count'),
    button(page, 'Gateway notification - Chưa đọc').click(),
  ])
  const result = await changed.json()
  assert.equal(result.id, item.id)
  assert.equal(result.read, true)
  assert.ok(result.readAt)
  assert.equal((await count.json()).unreadCount, 0)
  await button(page, 'Thông báo').waitFor()
  console.log('Notification list, mark-read and unread count passed')
}

async function verifyKafkaInbox(page, ticketId, ticketNumber) {
  const title = 'Phiếu ' + ticketNumber + ' đã được giải quyết'
  for (let attempt = 0; attempt < 10; attempt++) {
    await page.reload()
    const [list] = await Promise.all([
      expectResponse(page, 'GET', '/notifications'),
      page.getByRole('button', { name: /^Thông báo \(\d+ chưa đọc\)$/ }).click(),
    ])
    const matches = (await list.json()).content.filter(item =>
      item.ticketId === ticketId && item.type === 'TICKET_RESOLVED')
    if (!matches.length) {
      await page.waitForTimeout(500)
      continue
    }
    assert.equal(matches.length, 1)
    const [item] = matches
    assert.equal(item.title, title)
    assert.equal(item.read, false)
    const [changed] = await Promise.all([
      expectResponse(page, 'PATCH', '/notifications/' + item.id + '/read'),
      button(page, title + ' - Chưa đọc').click(),
    ])
    assert.ok((await changed.json()).readAt)
    console.log('Browser received and marked the Kafka resolution notification as read')
    return
  }
  assert.fail('Missing Kafka resolution notification')
}

async function createTicket(page) {
  const [categories] = await Promise.all([
    expectResponse(page, 'GET', '/categories'),
    page.getByRole('link', { name: 'Tạo phiếu' }).click(),
  ])
  assert.deepEqual((await categories.json()).map(item => item.code), [process.env.E2E_CATEGORY_CODE])
  await page.locator('#categoryId').selectOption(String(data.categoryId))
  await page.locator('#title').fill('Gateway browser workflow')
  await page.locator('#description').fill('Test repair for corridor light at campus entrance')
  await button(page, 'Chọn Campus chính').click()
  await page.getByLabel(/Impact scope/).fill('Lighting in the entrance corridor needs repair')
  await page.locator('input[type=file]').setInputFiles('../postman/fixtures/valid.png')
  const [response] = await Promise.all([
    expectResponse(page, 'POST', '/tickets', 201),
    button(page, 'Gửi phiếu').click(),
  ])
  const created = await response.json()
  assert.equal(response.headers().location, '/api/v1/tickets/' + created.id)
  assert.equal(created.status, 'SUBMITTED')
  await page.waitForURL(baseURL + '/tickets/' + created.id)
  await button(page, 'Xem ảnh valid.png').waitFor()
  return created
}

async function assign(page, ticket) {
  await page.goto(ticket)
  assert.equal((await action(page, 'Bắt đầu xem xét', ticket + '/review')).status, 'UNDER_REVIEW')
  const assigned = await action(page, 'Phân công', ticket + '/assign', dialog =>
    dialog.locator('input[name=candidate]:enabled').first().check())
  assert.equal(assigned.status, 'ASSIGNED')
  if (process.env.E2E_KAFKA === '1') {
    const change = () => action(page, 'Đổi kỹ thuật viên', ticket + '/reassign', async dialog => {
      await dialog.locator('input[name=candidate]:enabled').check()
      await dialog.locator('#ticket-reassign-reason').fill('Shift change for audit verification')
    })
    let replacement = await change()
    if (replacement.currentAssignment.technician.technicianId !== Number(data.technicianId)) {
      replacement = await change()
    }
    assert.equal(replacement.currentAssignment.technician.technicianId, Number(data.technicianId))
  }
}

async function repair(page, ticket, number) {
  await page.goto('/my-work')
  await page.getByRole('link', { name: number }).click()
  assert.equal((await action(page, 'Bắt đầu xử lý', ticket + '/start')).status, 'IN_PROGRESS')
  await action(page, 'Thêm nhật ký', ticket + '/work-logs', async dialog => {
    await dialog.locator('#work-content').fill('Checked and replaced entrance light')
    const now = new Date()
    const local = new Date(now.getTime() - now.getTimezoneOffset() * 60000)
    await dialog.locator('#work-startedAt').fill(local.toISOString().slice(0, 16))
  }, 201)
  await page.locator('#work-images').setInputFiles('../postman/fixtures/valid.jpg')
  await Promise.all([
    expectResponse(page, 'POST', ticket + '/attachments', 201),
    button(page, 'Tải ảnh kết quả').click(),
  ])
  await button(page, 'Xem ảnh valid.jpg').waitFor()
  const resolved = await action(page, 'Hoàn tất xử lý', ticket + '/resolve', dialog =>
    dialog.locator('#resolution-summary').fill('Entrance light is now operational'))
  assert.equal(resolved.status, 'RESOLVED')
}

async function closeTicket(page, ticket) {
  await page.reload()
  await button(page, 'Xem ảnh valid.jpg').click()
  const dialog = page.getByRole('dialog')
  const [file] = await Promise.all([
    page.waitForEvent('download'),
    dialog.getByText('Tải xuống', { exact: true }).click(),
  ])
  assert.deepEqual(readFileSync(await file.path()), readFileSync('../postman/fixtures/valid.jpg'))
  await dialog.getByText('Đóng', { exact: true }).click()
  await dialog.waitFor({ state: 'hidden' })
  assert.equal((await action(page, 'Đóng phiếu', ticket + '/close')).status, 'CLOSED')
}

async function report(page, number) {
  await Promise.all([expectResponse(page, 'GET', '/reports/tickets'), page.goto('/reports/tickets')])
  const row = page.getByRole('row').filter({ hasText: number })
  await row.getByText('Đã đóng', { exact: true }).waitFor()
  const [csv] = await Promise.all([
    page.waitForEvent('download'),
    button(page, 'CSV').click(),
    expectResponse(page, 'GET', '/reports/tickets/export'),
  ])
  assert.ok(csv.suggestedFilename().endsWith('.csv'))
  assert.ok(readFileSync(await csv.path(), 'utf8').includes(number))
}

try {
  const requester = await login('requester')
  if (process.env.E2E_KAFKA !== '1') await verifyInbox(requester)
  const { id, ticketNumber } = await createTicket(requester)
  const ticket = '/tickets/' + id
  const manager = await login('manager')
  await assign(manager, ticket)
  await repair(await login('technician'), ticket, ticketNumber)
  await closeTicket(requester, ticket)
  await report(manager, ticketNumber)
  if (process.env.E2E_KAFKA === '1') await verifyKafkaInbox(requester, id, ticketNumber)
  assert.deepEqual(errors, [])
  console.log('Browser workflow passed, including attachments, dashboard and CSV')
} finally {
  await browser.close()
}
