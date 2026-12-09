// Nxile: recipe fixes found by tools/recipe_audit.py (2026-12-07). Two recipes with the same crafting grid
// means only one of them ever comes out of the table, so each pair below gets a grid of its own.
ServerEvents.recipes(event => {
  // the same item from two mods: drop the copy
  event.remove({ id: 'twilightforest:copper_ingot_to_nuggets' })   // Immersive Engineering's copper nugget stays
  for (const k of ['ironwood', 'knightmetal', 'steeleaf']) event.remove({ id: `farmersknives:${k}_knife` }) // Dungeons Delight's stay
  event.remove({ id: 'minecraft:poisonous_potato_crate' })       // Dungeons Delight's copy of Crate Delight's crate
  event.remove({ id: 'cratedelight:apple_crate' })               // Vinery's apple bag packs 9 apples; crates still unpack
  event.remove({ id: 'cratedelight:sugar_bag' })                 // Supplementaries' sugar cube packs 9 sugar; bags still unpack
  event.remove({ id: 'regions_unexplored:yellow_bioshroom_from_tall_yellow_bioshroom' }) // the tall one makes yellow dye

  // Aether rings and Jewelry rings were both four ingots in a diamond
  // (no const inside these loops: KubeJS's Rhino keeps the first pass's value)
  for (const [m, nug] of [['gold', 'minecraft:gold_nugget'], ['iron', 'minecraft:iron_nugget'], ['copper', '#c:nuggets/copper']]) {
    event.remove({ id: `jewelry:${m}_ring` })
    event.shaped(`jewelry:${m}_ring`, [' I ', 'INI', ' I '], { I: `minecraft:${m}_ingot`, N: nug }).id(`jewelry:${m}_ring`)
  }

  // Simply Swords spears and sais were the Archers spears and Rogues daggers: a leather grip tells them apart
  for (const [m, ingot] of [['diamond', 'minecraft:diamond'], ['gold', 'minecraft:gold_ingot'], ['iron', 'minecraft:iron_ingot']]) {
    event.remove({ id: `simplyswords:${m}_spear` })
    event.shaped(`simplyswords:${m}_spear`, ['  X', ' # ', '# L'], { X: ingot, '#': '#c:rods/wooden', L: 'minecraft:leather' }).id(`simplyswords:${m}_spear`)
    event.remove({ id: `simplyswords:${m}_sai` })
    event.shaped(`simplyswords:${m}_sai`, [' X', '#L'], { X: ingot, '#': '#c:rods/wooden', L: 'minecraft:leather' }).id(`simplyswords:${m}_sai`)
  }

  // Macaw's bamboo shutter was the Supplementaries flute
  event.remove({ id: 'mcwwindows:bamboo_shutter' })
  event.shapeless('mcwwindows:bamboo_shutter', ['3x minecraft:bamboo', '#c:rods/wooden']).id('mcwwindows:bamboo_shutter')

  // Handcrafted's wood cup and plate were Display Delight's food plate and Supplementaries' item shelf (slab grids)
  event.remove({ id: 'handcrafted:wood_cup' })
  event.shapeless(Item.of('handcrafted:wood_cup', 3), ['3x #minecraft:wooden_slabs', 'minecraft:bowl']).id('handcrafted:wood_cup')
  event.remove({ id: 'handcrafted:wood_plate' })
  event.shapeless(Item.of('handcrafted:wood_plate', 3), ['3x #minecraft:wooden_slabs', '#c:rods/wooden']).id('handcrafted:wood_plate')
})
