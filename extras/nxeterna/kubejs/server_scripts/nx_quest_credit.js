// NxEterna: the quest book catches up with what a player has already done.
//
// Until 8 Dec the book ran in FTB Quests' "linear" mode, where a kill or an item only counts while its quest is
// unlocked. Bosses beaten earlier had to be fought again (owner, 8 Dec: "we have defeated a lot but need to refight
// in order to unlock"). The book now runs in "flexible" mode (config/ftbquests/quests/data.snbt), where progress in
// a locked quest is kept and the quest completes the moment it unlocks. That covers everything from now on.
//
// This script covers the past. Once per player, shortly after login, it reads what the game itself recorded:
//   kill tasks       the player's own kill statistics, or the advancement a mod grants for beating that boss
//   item tasks       the player's "crafted" and "picked up" statistics for that item
//   dimension tasks  the advancement for entering that dimension
// and stores that progress in the book. Never touched: repeatable quests, hand-in tasks (items are consumed),
// tasks that match item components or use a filter, and anything with no record (biomes, structures, checkmarks).
// Progress only ever goes up. No toasts (there can be over a hundred): one chat line instead.

const NX_QUEST_CREDIT = {
  version: 1,        // raise to run once more for everyone
  delayTicks: 200,   // after login: the quest book and the player's data are ready by then
  // boss -> advancements a mod grants for beating it (Twilight Forest also grants them to everyone in the fight)
  killAdvancements: {
    'twilightforest:naga': ['twilightforest:progress_naga'],
    'twilightforest:lich': ['twilightforest:progress_lich'],
    'twilightforest:minoshroom': ['twilightforest:progress_labyrinth'],
    'twilightforest:hydra': ['twilightforest:progress_hydra'],
    'twilightforest:knight_phantom': ['twilightforest:progress_knights'],
    'twilightforest:ur_ghast': ['twilightforest:progress_ur_ghast'],
    'twilightforest:alpha_yeti': ['twilightforest:progress_yeti'],
    'twilightforest:snow_queen': ['twilightforest:progress_glacier'],
    'minecraft:warden': ['deeperdarker:main/kill_warden', 'create_deep_dark:warden_kill'],
    'legendary_monsters:ancient_guardian': ['legendary_monsters:defeat_the_ancient_guardian']
  },
  // for every other mob: <mod>:kill_<name> and <mod>:defeat_<name>, exact names only, if the mod has one
  killAdvancementPatterns: ['kill_', 'defeat_'],
  dimensionAdvancements: {
    'minecraft:the_nether': ['minecraft:story/enter_the_nether'],
    'minecraft:the_end': ['minecraft:story/enter_the_end'],
    'twilightforest:twilight_forest': ['twilightforest:root'],
    'aether:the_aether': ['aether:enter_aether'],
    'eternal_starlight:starlight': ['eternal_starlight:enter_starlight'],
    'deeperdarker:otherside': ['deeperdarker:main/enter_otherside']
  }
}

const NxQcServerQuestFile = Java.loadClass('dev.ftb.mods.ftbquests.quest.ServerQuestFile')
const NxQcKillTask = Java.loadClass('dev.ftb.mods.ftbquests.quest.task.KillTask')
const NxQcItemTask = Java.loadClass('dev.ftb.mods.ftbquests.quest.task.ItemTask')
const NxQcDimensionTask = Java.loadClass('dev.ftb.mods.ftbquests.quest.task.DimensionTask')
const NxQcProgressChange = Java.loadClass('dev.ftb.mods.ftbquests.util.ProgressChange')
const NxQcStats = Java.loadClass('net.minecraft.stats.Stats')
const NxQcCompoundTag = Java.loadClass('net.minecraft.nbt.CompoundTag')
const NxQcBuiltInRegistries = Java.loadClass('net.minecraft.core.registries.BuiltInRegistries')
const NxQcResourceLocation = Java.loadClass('net.minecraft.resources.ResourceLocation')

// Rhino (KubeJS): `const` only at the top level of a function, never inside a try, if or loop body. It throws
// "redeclaration of var" there (seen live 26 Nov in nx_boss_credit.js). So every try below only calls a function.
// Vanilla getters that KubeJS replaces or hides are avoided: player.getUUID() does not exist for scripts (gate,
// 8 Dec) and player.getStats() is KubeJS's own wrapper; the profile and the player list give the real ones.

PlayerEvents.loggedIn(event => {
  const server = event.server
  const uuid = event.player.profile.getId()
  server.scheduleInTicks(NX_QUEST_CREDIT.delayTicks, () => nxQcSafeRun(server, uuid))
})

function nxQcSafeRun(server, uuid) {
  try {
    nxQcRun(server, uuid)
  } catch (e) {
    console.error('[nx_quest_credit] ' + e)   // never let a credit problem disturb a login
  }
}

function nxQcRl(id) {
  return /^[a-z0-9_.-]+:[a-z0-9_.\/-]+$/.test(id) ? NxQcResourceLocation.parse(id) : null
}

// true when the player has finished any of these advancements; ids the server does not have are skipped
function nxQcHasAdvancement(server, player, ids) {
  let rl = null
  let holder = null
  for (let i = 0; i < ids.length; i++) {
    rl = nxQcRl(ids[i])
    holder = rl ? server.getAdvancements().get(rl) : null
    if (holder && player.getAdvancements().getOrStartProgress(holder).isDone()) return true
  }
  return false
}

// what the task was saved with (the fields have no getters)
function nxQcData(server, task) {
  const tag = new NxQcCompoundTag()
  task.writeData(tag, server.registryAccess())
  return tag
}

function nxQcKills(server, stats, player, task) {
  const tag = nxQcData(server, task)
  if (String(tag.getString('custom_name')) !== '' || String(tag.getString('nbt_filter')) !== '') return 0   // statistics cannot tell
  const id = String(tag.getString('entity'))
  const rl = nxQcRl(id)
  if (!rl || String(tag.getString('entityTypeTag')) !== '') return 0   // tag tasks: no single statistic
  const found = NxQcBuiltInRegistries.ENTITY_TYPE.getOptional(rl)
  if (!found.isPresent()) return 0
  const kills = stats.getValue(NxQcStats.ENTITY_KILLED.get(found.get()))
  if (kills >= task.getMaxProgress()) return kills
  let ids = NX_QUEST_CREDIT.killAdvancements[id] || []
  const ns = id.split(':')[0]
  const name = id.split(':')[1]
  ids = ids.concat(NX_QUEST_CREDIT.killAdvancementPatterns.map(p => ns + ':' + p + name))
  return Math.max(kills, nxQcHasAdvancement(server, player, ids) ? 1 : 0)
}

function nxQcItems(server, stats, task) {
  if (task.consumesResources() || task.isTaskScreenOnly()) return 0
  const tag = nxQcData(server, task)
  const match = String(tag.getString('match_components'))
  if (match !== '' && match !== 'none') return 0
  const stack = task.getItemStack()
  if (stack.isEmpty()) return 0
  const id = String(NxQcBuiltInRegistries.ITEM.getKey(stack.getItem()))
  if (id.indexOf('ftbfiltersystem:') === 0 || id === 'ftbquests:missing_item') return 0
  let have = stats.getValue(NxQcStats.ITEM_CRAFTED.get(stack.getItem()))
  if (!task.isOnlyFromCrafting()) have += stats.getValue(NxQcStats.ITEM_PICKED_UP.get(stack.getItem()))
  return have >= task.getMaxProgress() ? have : 0   // items: all or nothing, as the book itself counts what is held
}

function nxQcDimension(server, player, task) {
  const ids = NX_QUEST_CREDIT.dimensionAdvancements[String(nxQcData(server, task).getString('dimension'))]
  return ids && nxQcHasAdvancement(server, player, ids) ? 1 : 0
}

function nxQcCompletedQuests(file, data) {
  let n = 0
  file.forAllQuests(quest => { if (data.isCompleted(quest)) n++ })
  return n
}

// one task; returns true when its progress went up
function nxQcTask(server, stats, player, data, uuid, task) {
  if (task.getQuest().canBeRepeated()) return false
  const max = task.getMaxProgress()
  const have = data.getProgress(task)
  if (have >= max) return false
  let amount = 0
  if (task instanceof NxQcKillTask) amount = nxQcKills(server, stats, player, task)
  else if (task instanceof NxQcItemTask) amount = nxQcItems(server, stats, task)
  else if (task instanceof NxQcDimensionTask) amount = nxQcDimension(server, player, task)
  else return false
  amount = Math.min(amount, max)
  if (amount <= have) return false
  // full: the quiet way (no toast per quest). A new ProgressChange means "reset" until told otherwise.
  // partial: nothing completes, so nothing is announced anyway
  if (amount >= max) task.forceProgressRaw(data, new NxQcProgressChange(task, uuid).setReset(false))
  else data.setProgress(task, amount)
  return data.getProgress(task) > have
}

function nxQcSafeTask(server, stats, player, data, uuid, task) {
  try {
    return nxQcTask(server, stats, player, data, uuid, task)
  } catch (e) {
    console.error('[nx_quest_credit] task ' + task + ': ' + e)   // one odd task must not stop the rest
    return false
  }
}

function nxQcRun(server, uuid) {
  const player = server.getPlayerList().getPlayer(uuid)   // null if they left again
  if (!player) return
  if (player.persistentData.getInt('nxQuestCredit') >= NX_QUEST_CREDIT.version) return
  const file = NxQcServerQuestFile.INSTANCE
  if (!file) return
  const found = file.getTeamData(player)
  if (!found.isPresent()) return
  const data = found.get()
  if (data.isLocked()) return
  const stats = server.getPlayerList().getPlayerStats(player)
  const before = nxQcCompletedQuests(file, data)
  let credited = 0
  file.getAllTasks().forEach(task => { if (nxQcSafeTask(server, stats, player, data, uuid, task)) credited++ })
  player.persistentData.putInt('nxQuestCredit', NX_QUEST_CREDIT.version)
  const done = nxQcCompletedQuests(file, data) - before
  console.info('[nx_quest_credit] ' + player.username + ': ' + credited + ' tasks credited, ' + done + ' quests completed')
  if (credited > 0) {
    player.tell(Text.gold('[NxEterna] ').append(Text.white('Quest book caught up with what you had already done: '
      + done + (done === 1 ? ' quest' : ' quests') + ' completed, ' + credited + (credited === 1 ? ' task' : ' tasks')
      + ' credited. Rewards are waiting in the book; credited tasks in locked quests complete when the quest unlocks.')))
  }
}
