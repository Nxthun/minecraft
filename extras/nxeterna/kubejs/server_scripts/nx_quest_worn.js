// NxEterna: worn accessories count for the quest book.
//
// Owner, 9 Dec: "some accessories like the cloud in a bottle dont unlock their rewards in the questbook".
// FTB Quests only looks at the normal inventory. An accessory that is worn (Curios slot or Accessories slot) is
// never seen, and most of them come out of chests, which leaves no statistic for nx_quest_credit.js either.
// On live 9 Dec two players wore a Cloud in a Bottle and neither had its quest.
//
// Every 30 seconds, for each online player: if what they wear has changed since the last look, every "have this
// item" task that matches a worn item gets that progress. Hand-in tasks, crafting-only tasks and repeatable quests
// are left alone. Progress only goes up. The book announces completions as usual (a few at most).
// Every 10 minutes everybody is looked at afresh, which also covers quests added by a book edit, a changed team
// and a task that failed once.
// The list of tasks by item is built once, at server start (it costs 0.1 to 0.3 s: gate, 9 Dec), and again only if
// the quest book is reloaded. A look then costs a few lookups.

const NX_QUEST_WORN = {
  everyTicks: 600,
  offset: 300,
  freshEvery: 20,    // looks; 20 x 30 s = 10 minutes
  maxErrorLines: 10  // per server start: a standing problem must not fill the log
}

const NxQwServerQuestFile = Java.loadClass('dev.ftb.mods.ftbquests.quest.ServerQuestFile')
const NxQwItemTask = Java.loadClass('dev.ftb.mods.ftbquests.quest.task.ItemTask')
const NxQwBuiltInRegistries = Java.loadClass('net.minecraft.core.registries.BuiltInRegistries')

// Rhino: declarations only at the top level, never inside an if, try or loop body (see nx_quest_credit.js)
let NxQwCurios = null
let NxQwAccessories = null
if (Platform.isLoaded('curios')) NxQwCurios = Java.loadClass('top.theillusivec4.curios.api.CuriosApi')
if (Platform.isLoaded('accessories')) NxQwAccessories = Java.loadClass('io.wispforest.accessories.api.AccessoriesCapability')

let NX_QUEST_WORN_SEEN = {}   // player id -> team and what they wore at the last look (empty after a restart or reload)
let NX_QUEST_WORN_INDEX = null   // { size, first, map }: the tasks by item, and how to tell that the book was reloaded
let NX_QUEST_WORN_LOOKS = 0
let NX_QUEST_WORN_ERRORS = 0

ServerEvents.tick(function (event) {
  const server = event.server
  if (server.tickCount % NX_QUEST_WORN.everyTicks !== NX_QUEST_WORN.offset) return
  const started = Date.now()
  NX_QUEST_WORN_LOOKS++
  if (NX_QUEST_WORN_LOOKS % NX_QUEST_WORN.freshEvery === 0) NX_QUEST_WORN_SEEN = {}
  server.players.forEach(function (player) { nxQwSafePlayer(player) })
  if (Date.now() - started > 150) console.warn('[nx_quest_worn] a look took ' + (Date.now() - started) + ' ms')
})

// build the list while nobody is on yet
ServerEvents.loaded(function (event) {
  event.server.scheduleInTicks(100, function () { nxQwSafeWarm() })
})

function nxQwSafeWarm() {
  try {
    if (NxQwServerQuestFile.INSTANCE) nxQwGetIndex(NxQwServerQuestFile.INSTANCE)
  } catch (e) {
    nxQwError('at start: ' + e)
  }
}

function nxQwError(text) {
  NX_QUEST_WORN_ERRORS++
  if (NX_QUEST_WORN_ERRORS <= NX_QUEST_WORN.maxErrorLines) console.error('[nx_quest_worn] ' + text)
}

function nxQwSafePlayer(player) {
  try {
    nxQwPlayer(player)
  } catch (e) {
    nxQwError(String(e))   // a problem here must never disturb play
  }
}

function nxQwItemId(stack) {
  return String(NxQwBuiltInRegistries.ITEM.getKey(stack.getItem()))
}

function nxQwCuriosStacks(player, out) {
  const found = NxQwCurios.getCuriosInventory(player)
  if (!found.isPresent()) return
  const handler = found.get().getEquippedCurios()
  let stack = null
  for (let i = 0; i < handler.getSlots(); i++) {
    stack = handler.getStackInSlot(i)
    if (!stack.isEmpty()) out.push(stack)
  }
}

function nxQwAccessoriesStacks(player, out) {
  const found = NxQwAccessories.getOptionally(player)
  if (!found.isPresent()) return
  const all = found.get().getAllEquipped()
  let stack = null
  for (let i = 0; i < all.size(); i++) {
    stack = all.get(i).stack()
    if (!stack.isEmpty()) out.push(stack)
  }
}

function nxQwWorn(player) {
  const out = []
  if (NxQwCurios) nxQwCuriosStacks(player, out)
  if (NxQwAccessories) nxQwAccessoriesStacks(player, out)
  return out
}

// tasks that a worn item can satisfy, by the id of the item the task shows; '*' = tasks with a filter item
function nxQwIndex(file) {
  const index = {}
  file.getAllTasks().forEach(function (task) {
    if (!(task instanceof NxQwItemTask)) return
    if (task.consumesResources() || task.isTaskScreenOnly() || task.isOnlyFromCrafting()) return
    if (task.getQuest().canBeRepeated()) return
    const shown = task.getItemStack()
    if (shown.isEmpty()) return
    let key = nxQwItemId(shown)
    if (key === 'ftbquests:missing_item') return
    if (key.indexOf('ftbfiltersystem:') === 0) key = '*'
    if (!index[key]) index[key] = []
    index[key].push(task)
  })
  return index
}

// the list is kept until the book changes: a reload makes new task objects (quest objects are equal only to themselves)
function nxQwGetIndex(file) {
  const all = file.getAllTasks()
  const size = all.size()
  const first = size > 0 ? all.get(0) : null
  const kept = NX_QUEST_WORN_INDEX
  if (kept && kept.size === size && (first === null || first.equals(kept.first))) return kept.map
  const started = Date.now()
  NX_QUEST_WORN_INDEX = { size: size, first: first, map: nxQwIndex(file) }
  console.info('[nx_quest_worn] task list built: ' + size + ' tasks, ' + Object.keys(NX_QUEST_WORN_INDEX.map).length + ' different items, ' + (Date.now() - started) + ' ms')
  return NX_QUEST_WORN_INDEX.map
}

function nxQwCount(task, worn) {
  let n = 0
  for (let i = 0; i < worn.length; i++) {
    if (task.test(worn[i])) n += worn[i].getCount()
  }
  return n
}

// one task; returns true when its progress went up
function nxQwTask(data, task, worn) {
  // asked again here: the kept list would not notice a task switched to hand-in or crafting-only in the book editor
  if (task.consumesResources() || task.isTaskScreenOnly() || task.isOnlyFromCrafting() || task.getQuest().canBeRepeated()) return false
  if (data.getProgress(task) >= task.getMaxProgress()) return false
  const amount = Math.min(nxQwCount(task, worn), task.getMaxProgress())
  if (amount <= data.getProgress(task)) return false
  data.setProgress(task, amount)
  return true
}

function nxQwSafeTask(data, task, worn) {
  try {
    return nxQwTask(data, task, worn)
  } catch (e) {
    nxQwError('task ' + task + ': ' + e)   // one odd task must not stop the rest
    return false
  }
}

function nxQwPlayer(player) {
  const worn = nxQwWorn(player)
  const who = String(player.profile.getId())
  const file = NxQwServerQuestFile.INSTANCE
  if (!file) return
  const found = file.getTeamData(player)
  if (!found.isPresent()) return
  const data = found.get()
  if (data.isLocked()) return
  const now = String(data.getTeamId()) + '|' + worn.map(function (stack) { return nxQwItemId(stack) + 'x' + stack.getCount() }).join(',')
  if (NX_QUEST_WORN_SEEN[who] === now) return
  NX_QUEST_WORN_SEEN[who] = now
  if (worn.length === 0) return
  const started = Date.now()
  const index = nxQwGetIndex(file)
  const done = {}
  let credited = 0
  let tasks = null
  let code = ''
  for (let i = 0; i <= worn.length; i++) {
    tasks = i < worn.length ? index[nxQwItemId(worn[i])] : index['*']
    if (!tasks) continue
    for (let k = 0; k < tasks.length; k++) {
      code = String(tasks[k].getCodeString())
      if (done[code]) continue
      done[code] = true
      if (nxQwSafeTask(data, tasks[k], worn)) credited++
    }
  }
  if (credited > 0) console.info('[nx_quest_worn] ' + player.username + ': ' + credited + ' quest tasks from worn accessories (' + (Date.now() - started) + ' ms)')
}
