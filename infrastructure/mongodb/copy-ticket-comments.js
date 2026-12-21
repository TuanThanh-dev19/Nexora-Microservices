// Run through migrate_ticket_comments.py with both comment writers stopped.
// The wrapper supplies the offline ID manifests and the local application credential.
const crypto = require("crypto")
const admin = db.getSiblingDB("admin")
admin.auth(process.env.MONGO_INITDB_ROOT_USERNAME, process.env.MONGO_INITDB_ROOT_PASSWORD)
const sourceDb = db.getSiblingDB(process.env.MONGO_INITDB_DATABASE)
const targetDb = db.getSiblingDB("nexora_ticket")
const username = "nexora_ticket_app"
const name = "ticket_comments"
const source = sourceDb.getCollection(name)
const target = targetDb.getCollection(name)
const indexes = [
    {key: {ticketId: 1, createdAt: 1}, name: "idx_comment_ticket_time"},
    {key: {legacySqlId: 1}, name: "uq_comment_legacy_sql_id", unique: true, sparse: true}
]

function check(condition, message) {
    if (!condition) throw new Error(message)
}

function validateIndexes(collection) {
    const existing = collection.getIndexes()
    for (const spec of indexes) {
        const index = existing.find(i => i.name === spec.name)
        check(index && JSON.stringify(index.key) === JSON.stringify(spec.key)
            && !!index.unique === !!spec.unique && !!index.sparse === !!spec.sparse
            && !index.partialFilterExpression && !index.expireAfterSeconds && !index.collation,
            "Unexpected index definition for " + spec.name)
    }
    check(existing.length === indexes.length + 1, "Review additional indexes before copying")
}

function encode(value) {
    return EJSON.stringify(value, {relaxed: false})
}

function digest(doc) {
    return crypto.createHash("sha256").update(encode(doc)).digest("hex")
}

const tickets = new Set(options.tickets)
const authors = new Set(options.authors)
function snapshot() {
    const rows = new Map()
    const hash = crypto.createHash("sha256")
    for (const doc of source.find().sort({_id: 1})) {
        check(tickets.has(String(doc.ticketId)), "Unresolved ticket reference")
        check(authors.has(String(doc.authorId)), "Unresolved author reference")
        const checksum = digest(doc)
        rows.set(encode(doc._id), checksum)
        hash.update(checksum)
    }
    return {rows, checksum: hash.digest("hex")}
}

function reconcile(expected, missing) {
    let count = 0
    for (const doc of target.find()) {
        check(expected.rows.get(encode(doc._id)) === digest(doc),
            "Target contains a different or additional document")
        if (missing) missing.delete(encode(doc._id))
        count++
    }
    return count
}

check(sourceDb.getName() !== targetDb.getName(), "Source and target must differ")
check(sourceDb.getCollectionNames().includes(name), "Missing source collection")
validateIndexes(source)
const before = snapshot()
const existing = targetDb.getCollectionNames().includes(name)
const missing = new Set(before.rows.keys())
const previous = existing ? reconcile(before, missing) : 0
const user = targetDb.getUser(username)
if (user) {
    check(user.roles.length === 1 && user.roles[0].role === "readWrite"
        && user.roles[0].db === targetDb.getName(), "Unexpected application roles")
    const connection = new Mongo("mongodb://127.0.0.1:27017")
    const runtime = connection.getDB(targetDb.getName())
    check(runtime.auth(username, options.password).ok === 1, "Invalid existing application login")
    runtime.getCollection(name).findOne()
    connection.close()
}
if (!existing) targetDb.createCollection(name)
for (const {key, ...settings} of indexes) target.createIndex(key, settings)
validateIndexes(target)

// Insert only missing IDs. A concurrent insert must fail instead of replacing a document.
let batch = []
source.find().forEach(doc => {
    const id = encode(doc._id)
    check(before.rows.get(id) === digest(doc), "Source changed or copy incomplete")
    if (missing.has(id)) batch.push(doc)
    if (batch.length === 500) {
        target.insertMany(batch)
        batch = []
    }
})
if (batch.length) target.insertMany(batch)
const count = reconcile(before)
check(count === before.rows.size && snapshot().checksum === before.checksum,
    "Source changed or copy incomplete")
if (!user) {
    targetDb.createUser({user: username, pwd: options.password,
        roles: [{role: "readWrite", db: targetDb.getName()}]})
}
print(JSON.stringify({source: before.rows.size, inserted: count - previous,
    target: count, sha256: before.checksum}))
