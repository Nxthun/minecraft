// Nxile: waystones are found in the world, not crafted (locked decision 9). Removes every recipe that makes a
// placeable teleport block: waystones (all stone styles), sharestones, portstones and warp plates.
// Scrolls, warp stones and warp dust stay: they only travel to waystones you have already found, and pay the XP cost.
ServerEvents.recipes(event => {
  event.remove({ output: /^waystones:([a-z_]+_)?waystone$/ })
  event.remove({ output: /^waystones:[a-z_]+_sharestone$/ })
  event.remove({ output: /^waystones:[a-z_]+_portstone$/ })
  event.remove({ output: 'waystones:warp_plate' })
})
