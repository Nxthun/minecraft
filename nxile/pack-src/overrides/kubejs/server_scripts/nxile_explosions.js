// Nxile: mobs never break blocks (locked decision 5). Explosions caused by a non-player
// (creepers, ghast fireballs, the wither, modded mobs) keep damage and knockback but break no blocks.
// Player-lit TNT and dispensers (no living source) still break blocks; claims are protected by OPAC.
LevelEvents.afterExplosion(event => {
  const source = event.exploder
  if (source != null && !source.isPlayer()) {
    event.removeAllAffectedBlocks()
  }
})
