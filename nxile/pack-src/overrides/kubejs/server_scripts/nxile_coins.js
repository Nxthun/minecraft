// Nxile: coins come only from the treasury (daily claim, rifts, quests). Numismatics 1.21.1 ships no coin
// recipes or coin loot (checked in the jar); this removes any recipe another mod or datapack adds later.
ServerEvents.recipes(event => {
  for (const c of ['spur', 'bevel', 'sprocket', 'cog', 'crown', 'sun']) {
    event.remove({ output: `numismatics:${c}` })
  }
})
