// Only ops may use FTB Essentials /nickname (owner, 6 Dec 2026: "restrict it").
// A nickname such as "[Dragon Slayer] Bob" would look like a title awarded with /award (nxeterna_ops).
// Ops keep /nickname and /nicknamefor; players keep the name they have.
ServerEvents.command(event => {
  if (String(event.commandName) !== 'nickname') return
  const src = event.parseResults.context.source
  if (src.hasPermission(2)) return
  src.sendFailure(Text.of('Only an op can change nicknames.'))
  event.cancel()
})
