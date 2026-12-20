// Local demo data only. Run against the application API after starting the backend.
import assert from 'node:assert/strict';

const base = (process.argv[2] ?? 'http://localhost:8080/api/v1').replace(/\/$/, '');
const { hostname, protocol } = new URL(base);
assert(protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(hostname),
  'This script only accepts a local HTTP API.');

const accountPassword = 'User@123';
const adminEmail = process.env.SEED_ADMIN_EMAIL ?? 'admin@nexora.test';
const adminPassword = process.env.SEED_ADMIN_PASSWORD ?? 'Demo@Nexora2026!';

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

async function login(email, password) {
  return (await api('/auth/login', { method: 'POST', body: { email, password } })).accessToken;
}

const token = await login(adminEmail, adminPassword);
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

const users = await list('/admin/users');
const specs = [
  ['requester123@gmail.com', 'Người báo cáo 123', 'REQUESTER'],
  ['tech123@gmail.com', 'Kỹ thuật viên 123', 'TECHNICIAN'],
  ['manager123@gmail.com', 'Quản lý 123', 'MANAGER'],
  ['admin123@gmail.com', 'Quản trị viên 123', 'ADMIN'],
];
let createdUsers = 0;
let technicianCreated = false;
let technician;
for (const [email, fullName, role] of specs) {
  let user = users.find(item => item.email.toLowerCase() === email);
  if (!user) {
    user = await post('/admin/users', { email, password: accountPassword, fullName, status: 'ACTIVE', roles: [role] });
    createdUsers++;
    technicianCreated = role === 'TECHNICIAN' || technicianCreated;
  }
  assert(user.status === 'ACTIVE' && user.roles.includes(role), `${email} has an incompatible status or role.`);
  await login(email, accountPassword);
  if (role === 'TECHNICIAN') technician = user;
}

const locations = [];
async function loadLocations(parentId) {
  for (const item of await get(`/locations?active=false${parentId ? `&parentId=${parentId}` : ''}`)) {
    locations.push(item);
    await loadLocations(item.id);
  }
}
await loadLocations();

let profile = await get(`/technicians/${technician.id}`);
if (technicianCreated) {
  profile = await put(`/technicians/${technician.id}`, { available: true, maxActiveTickets: 8 });
}
if (profile.skills.length === 0) {
  const skills = await get('/admin/skills');
  profile = await put(`/technicians/${technician.id}/skills`, {
    version: profile.version,
    skills: ['HVAC', 'PROJECTOR', 'PLUMBING', 'SAFETY'].map(code => {
      const skill = skills.find(item => item.code === code);
      assert(skill, `Missing skill ${code}`);
      return { skillId: skill.id, proficiencyLevel: 4 };
    }),
  });
}
if (profile.serviceAreas.length === 0) {
  const campusIds = locations.filter(item => item.type === 'CAMPUS' && item.active).map(item => item.id);
  assert(campusIds.length > 0, 'At least one active campus is required for the technician.');
  await put(`/technicians/${technician.id}/service-areas`, {
    version: profile.version,
    locationIds: campusIds,
  });
}

const rooms = locations.filter(item => item.type === 'ROOM');
const types = await list('/equipment-types');
const projector = types.find(item => item.code === 'PROJECTOR' && item.active);
assert(projector, 'An active PROJECTOR equipment type is required.');
const assets = await list('/assets');
let createdAssets = 0;
for (const room of rooms) {
  const eligible = assets.some(item => item.location?.id === room.id
    && ['ACTIVE', 'UNDER_MAINTENANCE'].includes(item.status));
  if (eligible) continue;
  const assetCode = `ROOM-PRJ-${room.id}`;
  assert(!assets.some(item => item.assetCode === assetCode), `Asset code ${assetCode} is already in use.`);
  assets.push(await post('/assets', {
    assetCode,
    equipmentTypeId: projector.id,
    locationId: room.id,
    serialNumber: `NX-${assetCode}`,
    description: `Máy chiếu tại ${room.name}`,
  }));
  createdAssets++;
}

const finalAssets = await list('/assets');
assert(rooms.every(room => finalAssets.some(item => item.location?.id === room.id
  && ['ACTIVE', 'UNDER_MAINTENANCE'].includes(item.status))), 'Some rooms still have no usable asset.');
console.log(`Verified ${specs.length} accounts; created ${createdUsers}.`);
console.log(`Verified assets in ${rooms.length} rooms; created ${createdAssets}.`);
