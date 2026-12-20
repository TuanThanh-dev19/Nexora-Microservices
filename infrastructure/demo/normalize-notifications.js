// Run with mongosh against the local Compose database after catalog migration.
const database = db.getSiblingDB(process.env.MONGO_INITDB_DATABASE || 'nexora');
const marker = /\[DEMO-\d{2}\] /g;
let updated = 0;
for (const item of database.notifications.find({
  $or: [{ title: /\[DEMO-\d{2}\] / }, { message: /\[DEMO-\d{2}\] / }],
})) {
  const fields = {};
  for (const key of ['title', 'message']) {
    if (typeof item[key] === 'string') fields[key] = item[key].replace(marker, '');
  }
  updated += database.notifications.updateOne({ _id: item._id }, { $set: fields }).modifiedCount;
}
printjson({ notificationsUpdated: updated });
