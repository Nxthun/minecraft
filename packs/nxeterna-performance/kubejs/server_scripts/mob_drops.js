// NxEterna: the End portal eyes (End Remastered). Each of these bosses leaves one eye when it dies.
//
// Until 9 Dec the eye was added to the boss's drop list. The Multiplayer Bosses mod throws that whole list away
// whenever two or more players were near the boss (it hands out loot bags instead), so group kills gave no eye:
// Hydra and Snow Queen on live, 6 Dec. Owner, 9 Dec: "make sure the eyes actually drop".
// Now the eye is put into the world directly when the boss dies, where no drop list can lose it. It glows, cannot
// burn or be blown up and does not despawn, and players nearby get one chat line.

const NX_EYE_DROPS = {
  'block_factorys_bosses:infernal_dragon': 'endrem:rogue_eye',      // Bosses' Rise
  'block_factorys_bosses:underworld_knight': 'endrem:magical_eye',  // Bosses' Rise
  'cataclysm:netherite_monstrosity': 'endrem:lost_eye',
  'twilightforest:hydra': 'endrem:evil_eye',
  'twilightforest:snow_queen': 'endrem:cold_eye',
  'eternal_starlight:starlight_golem': 'endrem:corrupted_eye',
  'eternal_starlight:lunar_monstrosity': 'endrem:witch_eye',
  'cataclysm:the_leviathan': 'endrem:exotic_eye',
  'cataclysm:maledictus': 'endrem:undead_eye',
  'cataclysm:ancient_remnant': 'endrem:old_eye',
  'cataclysm:ignis': 'endrem:nether_eye',
  'minecraft:wither': 'endrem:wither_eye'
}
const NX_EYE_TELL_RANGE = 128

// Rhino (KubeJS): declarations only at the top level of a function, never inside a try, if or loop body.

EntityEvents.death(function (event) {
  const entity = event.entity
  const eye = NX_EYE_DROPS[String(entity.type)]
  if (!eye) return
  const server = entity.server
  if (!server) return
  // one tick later: a boss that only pretends to die (a second phase) has its health back by then
  server.scheduleInTicks(1, function () { nxEyeSafeDrop(server, entity, eye) })
})

function nxEyeSafeDrop(server, entity, eye) {
  try {
    nxEyeDrop(server, entity, eye)
  } catch (e) {
    console.error('[mob_drops] ' + eye + ': ' + e)
  }
}

function nxEyeName(eye) {
  return eye.split(':')[1].split('_').map(function (w) { return w.charAt(0).toUpperCase() + w.substring(1) }).join(' ')
}

function nxEyeDrop(server, entity, eye) {
  if (entity.isAlive() && entity.getHealth() > 0) return   // it got up again
  if (entity.persistentData.getBoolean('nxEyeDropped')) return   // one eye per boss, whatever else happens
  const level = entity.level
  const x = entity.getX()
  const y = entity.getY() + 0.5
  const z = entity.getZ()
  const item = level.createEntity('minecraft:item')
  if (!item) throw new Error('no item entity could be made')
  item.setItem(Item.of(eye))
  item.setPos(x, y, z)
  item.setNoDespawn()
  item.setPickUpDelay(20)
  item.setGlowing(true)   // KubeJS name of setGlowingTag
  item.setInvulnerable(true)   // fire, lava and explosions leave it alone
  if (!level.addFreshEntity(item)) throw new Error('the eye could not be placed at ' + x.toFixed(0) + ' ' + y.toFixed(0) + ' ' + z.toFixed(0))
  entity.persistentData.putBoolean('nxEyeDropped', true)
  console.info('[mob_drops] ' + String(entity.type) + ' left ' + eye + ' at ' + x.toFixed(0) + ' ' + y.toFixed(0) + ' ' + z.toFixed(0))
  const r2 = NX_EYE_TELL_RANGE * NX_EYE_TELL_RANGE
  level.players.forEach(function (player) {
    if (player.distanceToSqr(x, y, z) > r2) return
    player.tell(Text.gold('[NxEterna] ').append(entity.getDisplayName()).append(Text.white(' left the ' + nxEyeName(eye)
      + '. It glows where the boss fell and will not despawn.')))
  })
}
