// Local demo setup. Bring each active building to four floors and each floor
// to six active rooms without renaming or deleting existing locations.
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
const children = parentId => get(`/locations?active=true${parentId ? `&parentId=${parentId}` : ''}`);

function codes(building) {
  switch (building.code) {
    case 'C2-BLD-A':
    case 'C2-BLD-B': {
      const letter = building.code.at(-1);
      return {
        floor: number => `C2-FL-${letter}${number}`,
        room: (floor, number) => `C2-ROOM-${letter}${floor}0${number}`,
        roomName: (floor, number) => `Phòng ${letter}${floor}0${number}`,
      };
    }
    case 'BLD-ALPHA':
      return {
        floor: number => `FL-ALPHA-${number}`,
        room: (floor, number) => `ROOM-A${floor}0${number}`,
        roomName: (floor, number) => `Phòng A${floor}0${number}`,
      };
    case 'Gamma_Building':
      return {
        floor: number => `Floor${number}_Gamma`,
        room: (floor, number) => `GAMMA-ROOM-G${floor}0${number}`,
        roomName: (floor, number) => `Phòng G${floor}0${number} tòa Gamma`,
      };
    default:
      return {
        floor: number => `BLD-${building.id}-F${number}`,
        room: (floor, number) => `BLD-${building.id}-R${floor}0${number}`,
        roomName: (floor, number) => `Phòng ${floor}0${number} · ${building.name}`,
      };
  }
}

const campuses = (await children()).filter(item => item.type === 'CAMPUS');
const buildings = [];
for (const campus of campuses) {
  buildings.push(...(await children(campus.id)).filter(item => item.type === 'BUILDING'));
}
assert(buildings.length > 0, 'No active buildings were found.');

let createdFloors = 0;
let createdRooms = 0;
for (const building of buildings) {
  const pattern = codes(building);
  for (let floorNumber = 1; floorNumber <= 4; floorNumber++) {
    const floorCode = pattern.floor(floorNumber);
    let floor = (await children(building.id)).find(item => item.code === floorCode);
    if (!floor) {
      floor = await post('/admin/locations', {
        code: floorCode,
        name: `Tầng ${floorNumber} · ${building.name}`,
        type: 'FLOOR', parentId: building.id,
        description: `Tầng ${floorNumber} của ${building.name}.`,
      });
      createdFloors++;
    }
    assert(floor.type === 'FLOOR' && floor.parentId === building.id && floor.active,
      `Location ${floorCode} is not an active floor of ${building.code}.`);

    const rooms = (await children(floor.id)).filter(item => item.type === 'ROOM');
    for (let roomNumber = 1; roomNumber <= 6 && rooms.length < 6; roomNumber++) {
      const roomCode = pattern.room(floorNumber, roomNumber);
      if (rooms.some(item => item.code === roomCode)) continue;
      const roomName = pattern.roomName(floorNumber, roomNumber);
      rooms.push(await post('/admin/locations', {
        code: roomCode, name: roomName, type: 'ROOM', parentId: floor.id,
        description: `${roomName} thuộc ${floor.name}.`,
      }));
      createdRooms++;
    }
    assert(rooms.length >= 6, `Floor ${floorCode} has fewer than six active rooms.`);
  }
}

for (const building of buildings) {
  const pattern = codes(building);
  const floors = (await children(building.id)).filter(item => item.type === 'FLOOR');
  for (let number = 1; number <= 4; number++) {
    const floor = floors.find(item => item.code === pattern.floor(number));
    assert(floor, `Missing floor ${number} in ${building.code}.`);
    assert((await children(floor.id)).filter(item => item.type === 'ROOM').length >= 6,
      `Floor ${floor.code} has fewer than six active rooms.`);
  }
}
console.log(`Verified ${buildings.length} active buildings, four floors and six rooms each.`);
console.log(`Created ${createdFloors} floors and ${createdRooms} rooms.`);
