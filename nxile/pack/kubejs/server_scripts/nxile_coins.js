// Nxile: coins come only from the treasury (daily claim, rifts, quests). The Nx Coin item has no recipe;
// this removes any recipe another mod or datapack adds for it later.
ServerEvents.recipes(event => {
  event.remove({ output: 'nxile:nx_coin' })
})
