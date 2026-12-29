const fs=require("node:fs"), {DatabaseSync}=require("node:sqlite"), assert=require("node:assert/strict");
const schema=n=>JSON.parse(fs.readFileSync("app/schemas/com.example.habittracker.data.database.HabitDatabase/"+n+".json")).database.entities;
const db=new DatabaseSync(":memory:");db.exec("PRAGMA foreign_keys=ON");
function create(db,v){for(const e of schema(v)) for(const stmt of [e,...e.indices||[]]) db.exec(stmt.createSql.replaceAll("$"+"{TABLE_NAME}",e.tableName))}
create(db,12);
const q=sql=>db.prepare(sql).all();
db.exec("insert into habits(id,name,icon,color) values(1,'Synthetic','T',42)");
const before=q("select * from habits");
db.exec(fs.readFileSync("app/build/bootstrap-check/migration.sql","utf8"));
assert.deepEqual(before,q("select * from habits"));
const expected=new DatabaseSync(":memory:");create(expected,16);
for(const e of schema(16)){const pragma="pragma table_info("+e.tableName+")";assert.deepEqual(q(pragma),expected.prepare(pragma).all())}
db.exec("insert into sync_origin values(1,'test',45,75,100); update habits set name='A' where id=1");
const boundary=q("select * from sync_dirty")[0].position;
db.exec("begin; delete from habits where id=1; rollback");
assert.equal(q("select * from sync_dirty")[0].position,boundary);
db.exec("update habits set name='B' where id=1; delete from sync_dirty where position<="+boundary);
assert.equal(q("select * from sync_dirty").length,1);
db.exec("delete from habits where id=1");
assert.equal(q("select removed from sync_dirty")[0].removed,1);
assert.equal(q("pragma foreign_key_check").length,0);
console.log("SQLite migration, schema, rollback, queue boundary and deletion passed")
