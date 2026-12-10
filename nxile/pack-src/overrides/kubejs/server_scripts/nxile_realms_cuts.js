// Nxile: realms-loop-v1 pack cuts (2026-12-09, research_notes/realms/pack-cuts.md). Nothing may store items safely
// across dimensions, lock storage against raiders, or teleport into another player's Domain. Each id below was checked
// against the pack's jar (data/<mod>/recipe/<id>.json). Removed by recipe id (some are special recipe types with no
// readable output) and by output (catches copies other mods or datapacks add later).
const NX_CUT_RECIPES = [
  'minecraft:ender_chest',                  // cross-dimension safe storage beats the 9-slot vault
  'mekanism:personal_chest',                // owner-locked storage: a second vault raiders can't open
  'mekanism:personal_barrel',
  'mekanism:security_desk',                 // locks blocks against raiders
  'mekanism:teleporter',                    // frequency teleport across dimensions
  'mekanism:portable_teleporter',
  'mekanism:portable_qio_dashboard',        // remote deposit into your own Domain mid-raid
  'supplementaries:safe',                   // owner-locked storage
  'supplementaries:present', 'supplementaries:present_2', 'supplementaries:present_dye',   // gifts bypass /trade
  'supplementaries:trapped_present', 'supplementaries:trapped_present_2', 'supplementaries:trapped_present_3',
  'pneumaticcraft:security_station',        // blocks interaction for non-whitelisted players
  'sophisticatedbackpacks:void_upgrade',    // plan: backpacks get no ender or void upgrades
  'sophisticatedbackpacks:advanced_void_upgrade',
]
const NX_CUT_ITEMS = [
  'minecraft:ender_chest',
  'mekanism:personal_chest', 'mekanism:personal_barrel', 'mekanism:security_desk',
  'mekanism:teleporter', 'mekanism:portable_teleporter', 'mekanism:portable_qio_dashboard',
  'supplementaries:safe', 'pneumaticcraft:security_station',
  'sophisticatedbackpacks:void_upgrade', 'sophisticatedbackpacks:advanced_void_upgrade',
]
// presents and trapped presents: an undyed item and 16 colours each (item ids from the jar's item models)
const NX_PRESENTS = []
;['', '_white', '_orange', '_magenta', '_light_blue', '_yellow', '_lime', '_pink', '_gray', '_light_gray', '_cyan',
  '_purple', '_blue', '_brown', '_green', '_red', '_black'].forEach(c => {
  NX_PRESENTS.push('supplementaries:present' + c)
  NX_PRESENTS.push('supplementaries:trapped_present' + c)
})

ServerEvents.recipes(event => {
  NX_CUT_RECIPES.forEach(id => event.remove({ id: id }))
  NX_CUT_ITEMS.concat(NX_PRESENTS).forEach(item => event.remove({ output: item }))
})

// EMI hides anything in this tag (the Nxile mod already uses it for its gate blocks)
ServerEvents.tags('item', event => {
  event.add('c:hidden_from_recipe_viewers', NX_CUT_ITEMS.concat(NX_PRESENTS))
})
