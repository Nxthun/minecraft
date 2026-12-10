set -u
# UI audit shots (owner, Dec 9: "quality check on the ui; the chat looks boring and plain"): one realistic session
# of chat traffic (players, rifts, coins, levels, titles, deaths) and the main screens, as screenshots in
# lclient/shots/ui-*.png. Run on altair after `NAME=NxileTestA bash ingame_check.sh up`.
T=~/nxile-test; S=$T/server
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r' | grep -v '^>' ; }
A=NxileTestA
O="execute in minecraft:overworld run"
X=-420; Z=380; Y=120
calm(){ CLA key ESC >/dev/null; sleep 0.8; }
say(){ CLA key t >/dev/null; sleep 0.7; CLA key "text:$1" >/dev/null; sleep 0.3; CLA key ENTER >/dev/null; sleep 1.5; }
R "gamemode survival $A" "time set 1000" "weather clear" "difficulty normal" "gamerule doMobSpawning false" "nxile rift closeall" >/dev/null
R "$O forceload add $X $Z" >/dev/null; sleep 2
R "$O fill $((X-8)) $((Y-1)) $((Z-8)) $((X+8)) $((Y-1)) $((Z+8)) minecraft:grass_block" "$O fill $((X-8)) $Y $((Z-8)) $((X+8)) $((Y+5)) $((Z+8)) minecraft:air" \
  "$O tp $A $X.5 $Y $Z.5 30 10" >/dev/null
CLA wait-ready --settle 3 >/dev/null; sleep 3; calm
CLA screenshot ui-world.png >/dev/null

# a realistic minute of chat
say "anyone up for a rift?"
R "tellraw @a {\"translate\":\"nxile.chat.text\",\"with\":[{\"text\":\"Kaito\",\"color\":\"#7ee08a\"},\"yeah, D rank? meet at the haven\"]}" >/dev/null; sleep 1
R "execute as $A run nxile daily" >/dev/null; sleep 1
R "execute as $A at $A run nxile rift open D" >/dev/null; sleep 2
R "nxile xp $A 400" >/dev/null; sleep 1
R "execute as $A run pay $A 5" >/dev/null; sleep 1
R "nxile title grant $A thornbreaker" >/dev/null; sleep 1
R "give $A nxile:nx_coin 37" >/dev/null; sleep 2
R "advancement grant $A only minecraft:story/mine_stone" >/dev/null; sleep 1
say "omw"
R "tellraw @a {\"text\":\"Kaito was slain by Brood Mother\"}" >/dev/null; sleep 1
calm; sleep 1
CLA screenshot ui-chat-closed.png >/dev/null
CLA key t >/dev/null; sleep 1.5
CLA screenshot ui-chat-open.png >/dev/null
calm

# tab list (held), inventory, profile
( CLA key TAB --hold 4 >/dev/null & ); sleep 2; CLA screenshot ui-tab.png >/dev/null; sleep 3
CLA key e >/dev/null; sleep 2; CLA screenshot ui-inventory.png >/dev/null; calm
say "/nxile profile"; sleep 1; CLA key t >/dev/null; sleep 1; CLA screenshot ui-profile.png >/dev/null; calm

# Haven hub
R "execute as $A run hub" >/dev/null; sleep 6; calm
CLA screenshot ui-haven.png >/dev/null

R "nxile title revoke $A thornbreaker" "nxile rift closeall" "$O forceload remove $X $Z" "gamerule doMobSpawning true" >/dev/null
echo "UI AUDIT DONE: $(ls $T/lclient/shots/ui-*.png | wc -l) shots"
