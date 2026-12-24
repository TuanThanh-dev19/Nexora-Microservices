const env = process.env
const admin = db.getSiblingDB('admin')
if (!admin.auth(env.MONGO_USERNAME, env.MONGO_PASSWORD).ok) throw Error('Admin authentication failed')
for (const service of ['ticket', 'notification']) {
  const target = db.getSiblingDB('nexora_' + service)
  const user = target.getName() + '_app'
  const pwd = env[service.toUpperCase() + '_MONGO_PASSWORD']
  if (!/^[A-Za-z0-9_-]{20,96}$/.test(pwd || '')) throw Error('Invalid credential format')
  if (!target.getUser(user)) {
    target.createUser({ user, pwd, roles: [{ role: 'readWrite', db: target.getName() }] })
  }
  const client = new Mongo('mongodb://mongodb:27017').getDB(target.getName())
  if (!client.auth(user, pwd).ok) throw Error('Application authentication failed')
  print('Verified ' + target.getName())
}
