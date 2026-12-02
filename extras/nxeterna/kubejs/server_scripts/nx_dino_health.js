// NxEterna: Archie's Dinosaurs ships its structure creatures with old, low health saved inside the structure files
// (Lushsaur 50 of 120, Obsidiceratops 40 of 100, Coralosaur 50 of 224, Therimoss 80 of 98), so the ones found
// buried or nesting in the world looked wounded (owner, 2026-12-01). Each creature of these four kinds is brought
// to full health ONCE, the first time it enters the world after this script exists; wounds it takes later stay.
// Babies are capped to their own smaller maximum by the mod on their first tick.
const NX_DINO_FULL_HEALTH = ['ec_ad:lushsaur', 'ec_ad:obsidiceratops', 'ec_ad:coralosaur', 'ec_ad:therimoss']
const NX_DINO_FLAG = 'nx_full_health_once'

EntityEvents.spawned(event => {
  let e = event.entity
  if (!e || NX_DINO_FULL_HEALTH.indexOf(String(e.type)) < 0) return
  try {
    let pd = e.persistentData
    if (pd.getBoolean(NX_DINO_FLAG)) return
    pd.putBoolean(NX_DINO_FLAG, true)
    if (e.health < e.maxHealth) e.setHealth(e.maxHealth)
  } catch (err) {
    console.error('[nx_dino_health] ' + err)
  }
})
