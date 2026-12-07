// Nxile: recipe fixes found by tools/recipe_audit.py (2026-12-07). Two recipes with the same crafting grid
// means only one of them ever comes out of the table, so each pair below gets a grid of its own.
ServerEvents.recipes(event => {
  // the same item from two mods: drop the copy
  event.remove({ id: 'immersiveengineering:crafting/copper_ingot_to_nugget_copper' })   // Create's copper nugget stays
  event.remove({ id: 'twilightforest:copper_ingot_to_nuggets' })
  event.remove({ id: 'immersiveengineering:crafting/netherite_ingot_to_nugget_netherite' }) // Create Deco's stays
  for (const k of ['ironwood', 'knightmetal', 'steeleaf']) event.remove({ id: `farmersknives:${k}_knife` }) // Dungeons Delight's stay
  event.remove({ id: 'minecraft:poisonous_potato_crate' })       // Dungeons Delight's copy of Crate Delight's crate
  event.remove({ id: 'cratedelight:apple_crate' })               // Vinery's apple bag packs 9 apples; crates still unpack
  event.remove({ id: 'cratedelight:sugar_bag' })                 // Supplementaries' sugar cube packs 9 sugar; bags still unpack
  event.remove({ id: 'regions_unexplored:yellow_bioshroom_from_tall_yellow_bioshroom' }) // the tall one makes yellow dye

  // Aether rings, Jewelry rings and Create Deco supports were all four ingots in a diamond
  // (no const inside these loops: KubeJS's Rhino keeps the first pass's value)
  for (const [m, nug] of [['gold', 'minecraft:gold_nugget'], ['iron', 'minecraft:iron_nugget'], ['copper', '#c:nuggets/copper']]) {
    event.remove({ id: `jewelry:${m}_ring` })
    event.shaped(`jewelry:${m}_ring`, [' I ', 'INI', ' I '], { I: `minecraft:${m}_ingot`, N: nug }).id(`jewelry:${m}_ring`)
  }
  for (const m of ['iron', 'copper']) {
    event.remove({ id: `createdeco:${m}_support` })
    event.shaped(Item.of(`createdeco:${m}_support`, 4), [' I ', 'ISI', ' I '], { I: `minecraft:${m}_ingot`, S: `create:${m}_sheet` }).id(`createdeco:${m}_support`)
  }

  // Simply Swords spears and sais were the Archers spears and Rogues daggers: a leather grip tells them apart
  for (const [m, ingot] of [['diamond', 'minecraft:diamond'], ['gold', 'minecraft:gold_ingot'], ['iron', 'minecraft:iron_ingot']]) {
    event.remove({ id: `simplyswords:${m}_spear` })
    event.shaped(`simplyswords:${m}_spear`, ['  X', ' # ', '# L'], { X: ingot, '#': '#c:rods/wooden', L: 'minecraft:leather' }).id(`simplyswords:${m}_spear`)
    event.remove({ id: `simplyswords:${m}_sai` })
    event.shaped(`simplyswords:${m}_sai`, [' X', '#L'], { X: ingot, '#': '#c:rods/wooden', L: 'minecraft:leather' }).id(`simplyswords:${m}_sai`)
  }

  // the jar packager was the barrel packager's exact recipe: glass in place of the iron
  event.remove({ id: 'create_factory_logistics:jar_packager' })
  event.shaped('create_factory_logistics:jar_packager', [' C ', 'CXC', 'RGR'],
    { C: 'minecraft:copper_ingot', X: 'create:copper_casing', R: 'minecraft:redstone', G: 'minecraft:glass' }).id('create_factory_logistics:jar_packager')
  // Create Deco brass sheet metal was Create Big Cannons' cartridge sheet
  event.remove({ id: 'createdeco:brass_sheet_metal' })
  event.shapeless(Item.of('createdeco:brass_sheet_metal', 4), ['4x create:brass_sheet', 'create:brass_nugget']).id('createdeco:brass_sheet_metal')
  // Macaw's bamboo shutter was the Supplementaries flute
  event.remove({ id: 'mcwwindows:bamboo_shutter' })
  event.shapeless('mcwwindows:bamboo_shutter', ['3x minecraft:bamboo', '#c:rods/wooden']).id('mcwwindows:bamboo_shutter')

  // Handcrafted's wood cup and plate were Display Delight's food plate and Supplementaries' item shelf (slab grids)
  event.remove({ id: 'handcrafted:wood_cup' })
  event.shapeless(Item.of('handcrafted:wood_cup', 3), ['3x #minecraft:wooden_slabs', 'minecraft:bowl']).id('handcrafted:wood_cup')
  event.remove({ id: 'handcrafted:wood_plate' })
  event.shapeless(Item.of('handcrafted:wood_plate', 3), ['3x #minecraft:wooden_slabs', '#c:rods/wooden']).id('handcrafted:wood_plate')

  // Interiors' "dye a chair" recipes use the pre-1.21 tag c:<colour>_dyes, which is empty now: every one was uncraftable
  for (const c of ['white', 'orange', 'magenta', 'light_blue', 'yellow', 'lime', 'pink', 'gray', 'light_gray', 'cyan',
                   'purple', 'blue', 'brown', 'green', 'red', 'black']) {
    for (const k of ['chair', 'floor_chair']) {
      event.remove({ id: `interiors:crafting/${k}/${c}_${k}_from_other_${k}` })
      event.shapeless(`interiors:${c}_${k}`, [`#interiors:${k}s`, `#c:dyes/${c}`]).id(`interiors:crafting/${k}/${c}_${k}_from_other_${k}`)
    }
  }

  // Create Deco's "dye a placard white" recipe uses the pre-1.21 ingredient format and never loads
  event.shapeless('create:placard', ['#createdeco:placards', 'minecraft:white_dye']).id('createdeco:placard')
})
