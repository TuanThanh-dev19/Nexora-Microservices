// Local demo setup. Creates sample TVs and publishes a report form without
// duplicate room-number or asset-code inputs.
import assert from 'node:assert/strict';

const base = (process.argv[2] ?? 'http://localhost:8080/api/v1').replace(/\/$/, '');
const { hostname, protocol } = new URL(base);
assert(protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(hostname),
  'This script only accepts a local HTTP API.');

async function api(route, { method = 'GET', token, body } = {}) {
  const response = await fetch(`${base}${route}`, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body ? { 'Content-Type': 'application/json' } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(30000),
  });
  if (!response.ok) throw new Error(`${method} ${route}: HTTP ${response.status} ${await response.text()}`);
  return response.status === 204 ? null : response.json();
}

const email = process.env.SEED_ADMIN_EMAIL ?? 'admin123@gmail.com';
const password = process.env.SEED_ADMIN_PASSWORD ?? 'User@123';
const token = (await api('/auth/login', { method: 'POST', body: { email, password } })).accessToken;
const get = route => api(route, { token });
const post = (route, body) => api(route, { method: 'POST', token, body });
const put = (route, body) => api(route, { method: 'PUT', token, body });

async function list(route) {
  const items = [];
  for (let page = 0; ; page++) {
    const result = await get(`${route}${route.includes('?') ? '&' : '?'}page=${page}&size=100`);
    if (Array.isArray(result)) return result;
    items.push(...result.content);
    if (page + 1 >= result.totalPages) return items;
  }
}

const types = await list('/equipment-types?active=false');
let tvType = types.find(item => item.code === 'TELEVISION');
if (!tvType) {
  tvType = await post('/admin/equipment-types', {
    code: 'TELEVISION', name: 'TIVI', description: 'Màn hình TIVI trong phòng học.',
  });
}
assert(tvType.active, 'The TELEVISION equipment type must be active.');

const locations = [];
async function loadLocations(parentId) {
  for (const item of await get(`/locations?active=true${parentId ? `&parentId=${parentId}` : ''}`)) {
    locations.push(item);
    await loadLocations(item.id);
  }
}
await loadLocations();
const rooms = locations.filter(item => item.type === 'ROOM');
assert(rooms.length > 0, 'No active rooms were found.');

const assets = await list('/assets');
let createdAssets = 0;
for (const room of rooms) {
  if (assets.some(item => item.location?.id === room.id
      && item.equipmentType?.id === tvType.id
      && ['ACTIVE', 'UNDER_MAINTENANCE'].includes(item.status))) continue;
  const assetCode = `TV-ROOM-${room.id}`;
  assert(!assets.some(item => item.assetCode === assetCode), `Asset code ${assetCode} is already in use.`);
  assets.push(await post('/assets', {
    assetCode,
    equipmentTypeId: tvType.id,
    locationId: room.id,
    serialNumber: `NX-${assetCode}`,
    description: `Màn hình TIVI tại ${room.name}`,
  }));
  createdAssets++;
}

const categories = await get('/admin/categories');
let category = categories.find(item => item.code === 'SLIDE_BROKEN');
if (!category) {
  category = await post('/admin/categories', {
    code: 'SLIDE_BROKEN', name: 'Màn hình TIVI hỏng',
    description: 'Màn hình TIVI trong lớp học gặp vấn đề.',
    assetPolicy: 'REQUIRED', locationRequired: true,
    defaultPriority: 'NORMAL', active: true,
  });
}
assert(category.active && category.assetPolicy === 'REQUIRED',
  'The TV category must be active and require an asset.');

const versions = await get(`/admin/categories/${category.id}/form-versions`);
if (!versions.some(item => item.status === 'PUBLISHED')) {
  const draftVersion = versions.find(item => item.status === 'DRAFT');
  const draft = draftVersion
    ? await get(`/admin/form-versions/${draftVersion.id}`)
    : await post(`/admin/categories/${category.id}/form-versions/drafts`);
  const skills = await get('/admin/skills');
  const slas = await get('/sla-policies');
  const skill = skills.find(item => item.code === 'PROJECTOR' && item.active);
  const sla = slas.find(item => item.priority === 'NORMAL' && item.active);
  assert(skill && sla, 'An active PROJECTOR skill and NORMAL SLA are required.');
  const configured = await put(`/admin/form-versions/${draft.id}`, {
    revision: draft.revision,
    requiresEquipment: true,
    minAttachments: 0,
    defaultSkillId: skill.id,
    defaultSlaPolicyId: sla.id,
    fields: [{
      fieldKey: 'screen_image', label: 'Ảnh màn hình lỗi', fieldType: 'IMAGE',
      helpText: 'Nếu có, chụp rõ hiện tượng trên màn hình.',
      placeholder: null, required: false, active: true, displayOrder: 0,
      validationRules: { maxFiles: 3, maxSizeBytes: 5242880, allowedTypes: ['image/jpeg', 'image/png'] },
      options: [],
    }],
  });
  await post(`/admin/form-versions/${configured.id}/publish`, { revision: configured.revision });
}

const published = await get(`/categories/${category.id}/published-form`);
assert(published.status === 'PUBLISHED'
  && published.fields.every(item => !['room_number', 'asset_code'].includes(item.fieldKey)),
  'The published TV form is unavailable or contains duplicate inputs.');
const finalAssets = await list('/assets');
assert(rooms.every(room => finalAssets.some(item => item.location?.id === room.id
  && item.equipmentType?.id === tvType.id
  && ['ACTIVE', 'UNDER_MAINTENANCE'].includes(item.status))), 'A room is missing a usable TV asset.');
console.log(`Published TV category ${category.code}; created ${createdAssets} TV assets for ${rooms.length} active rooms.`);
