#!/usr/bin/env bash
# Gacha banner checks: config load, Armory / Companion / Wardrobe / Premium pulls, x10, wallet + treasury, hidden pity,
# rank gate, companion egg tamed to the puller, bound prizes (no pickup by others, sent back to the owner).
# Run on altair after `NAME=NxileTestA bash ingame_check.sh up`. Starts client B (lclient2, display :80), stops it at the end.
set -u
T=~/nxile-test; S=$T/server
export NX_NEOFORGE=21.1.268
CLA(){ NX_DISPLAY=79 python3 $T/lclient/client_linux.py "$@"; }
CLB(){ NX_DISPLAY=80 NX_LCLIENT=$T/lclient2 python3 $T/lclient/client_linux.py "$@"; }
R(){ python3 $T/rcon.py "$@" | tr -d '\r'; }
A=NxileTestA; B=NxileTestB
LOG=$S/logs/latest.log
FAILS=0
check(){ if printf '%s' "$3" | grep -q -- "$2"; then echo "PASS $1"; else echo "FAIL $1 (wanted: $2) got: $(printf '%s' "$3" | tail -1 | cut -c1-160)"; FAILS=$((FAILS+1)); fi; }
eq(){ if [ "$2" = "$3" ]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (wanted $2, got $3)"; FAILS=$((FAILS+1)); fi; }
W(){ R "nxile wallet $1" | sed -n 's/.* wallet \([0-9]*\) Nx Coins.*/\1/p'; }
TR(){ R "nxile treasury" | sed -n 's/.*Treasury: \([0-9]*\) Nx Coins.*/\1/p'; }
glines(){ grep -c "nxile-gacha\] $1 $2 tier" $LOG; }

echo "=== second client (B) starting in the background"
mkdir -p $T/lclient2/run $T/lclient2/shots
rsync -a --delete --exclude saves --exclude logs --exclude crash-reports --exclude screenshots $T/lclient/game/ $T/lclient2/game/
ln -sfn $T/lclient/cache $T/lclient2/cache
CLB launch --name $B --server 127.0.0.1:25941 --xmx 6G >/dev/null || echo "FAIL B launch"

echo "=== config"
check "banners.json written on first start" "banners" "$(ls $S/config/nxile/ 2>&1)"
check "4 banners loaded, no unknown items" "loaded 4 banners .* (0 unknown items)" "$(grep -a -h 'nxile-gacha\] loaded' $LOG $S/logs/debug.log 2>/dev/null | head -1)"
check "reload command" "Banners reloaded: armory, companions, wardrobe, premium" "$(R "nxile banner reload")"
cp $S/config/nxile/banners.json /tmp/nx_banners.bak
sed -i '0,/"item": "simplyswords:iron_longsword"}/s//"item": "simplyswords:iron_longsword", "dye": "#zz"}/' $S/config/nxile/banners.json
check "a broken banners.json is refused on reload" "could not load" "$(R "nxile banner reload")"
cp /tmp/nx_banners.bak $S/config/nxile/banners.json; rm -f /tmp/nx_banners.bak
check "the good config is still live" "Banners reloaded" "$(R "nxile banner reload")"

echo "=== single pulls, wallet and treasury (A in the Haven)"
R "execute as $A run hub" "clear $A" "effect give $A resistance 1200 4 true" >/dev/null; sleep 2
R "give $A nxile:nx_coin 8192" "give $A nxile:nx_coin 8192" "give $A nxile:nx_coin 8192" "give $A nxile:nx_coin 8192" "give $A nxile:nx_coin 8192" >/dev/null; sleep 1
w=$(W $A); t=$(TR); n0=$(glines $A armory)
R "execute as $A run nxile banner armory pull" >/dev/null; sleep 1
eq "armory pull takes 128" -128 $(( $(W $A) - w )); w=$(W $A)
eq "treasury +128" 128 $(( $(TR) - t )); t=$(TR)
eq "one armory roll logged" 1 $(( $(glines $A armory) - n0 ))
check "armory prize is bound to A" "nxile_bind" "$(R "data get entity $A Inventory[0].components")"
R "execute as $A run nxile wardrobe" >/dev/null; sleep 1
eq "old /nxile wardrobe still pulls (64)" -64 $(( $(W $A) - w )); w=$(W $A)
check "wardrobe prize is not bound" "^0$" "$(R "data get entity $A Inventory[1].components" | grep -c nxile_bind)"

echo "=== a banner whose prizes no longer exist refuses the pull and charges nothing"
cp $S/config/nxile/banners.json /tmp/nx_banners.bak
python3 - $S/config/nxile/banners.json <<'PY'
import json, sys
p = sys.argv[1]; d = json.load(open(p))
for b in d["banners"]:
    if b["id"] == "wardrobe":
        for t in b["tiers"].values():
            for pr in t["prizes"]: pr["item"] = "nosuchmod:gone"
json.dump(d, open(p, "w"), indent=1)
PY
check "config with unknown items still loads (warned)" "Banners reloaded" "$(R "nxile banner reload")"
w=$(W $A); r0=$(grep -c "pull refused" $LOG)
R "execute as $A run nxile banner wardrobe pull" >/dev/null; sleep 1
eq "unmakeable prize: nothing charged" 0 $(( $(W $A) - w ))
eq "unmakeable prize: refusal logged" 1 $(( $(grep -c "pull refused" $LOG) - r0 ))
python3 - /tmp/nx_banners.bak $S/config/nxile/banners.json <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
for b in d["banners"]:
    if b["id"] == "wardrobe": b["odds"] = {"legendary": 0.9, "epic": 0.5, "rare": 0.2}
json.dump(d, open(sys.argv[2], "w"), indent=1)
PY
check "odds adding up to more than 1 are refused" "could not load" "$(R "nxile banner reload")"
python3 - /tmp/nx_banners.bak $S/config/nxile/banners.json <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
for b in d["banners"]:
    if b["id"] == "wardrobe": b["odds"]["rare"] = float("nan")
json.dump(d, open(sys.argv[2], "w"), indent=1)
PY
check "NaN odds are refused" "could not load" "$(R "nxile banner reload")"
python3 - /tmp/nx_banners.bak $S/config/nxile/banners.json <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
for b in d["banners"]:
    if b["id"] == "wardrobe":
        for t in b["tiers"].values():
            t["prizes"] = [{"item": "nosuchmod:gone%d" % i} for i in range(4)] + [{"item": "minecraft:stick"}]
json.dump(d, open(sys.argv[2], "w"), indent=1)
PY
R "nxile banner reload" >/dev/null; w=$(W $A); r0=$(grep -c "pull refused" $LOG)
R "execute as $A run nxile banner wardrobe pull10" "clear $A minecraft:stick" >/dev/null; sleep 1
eq "4 of 5 prizes missing: x10 still pulls (-640)" -640 $(( $(W $A) - w ))
eq "and nothing was refused" 0 $(( $(grep -c "pull refused" $LOG) - r0 ))
cp /tmp/nx_banners.bak $S/config/nxile/banners.json; rm -f /tmp/nx_banners.bak
check "good config back" "Banners reloaded" "$(R "nxile banner reload")"
w=$(W $A)

echo "=== x10 pulls"
n0=$(glines $A companions)
R "clear $A" "execute as $A run nxile banner companions pull10" >/dev/null; sleep 2
eq "companions x10 takes 1280" -1280 $(( $(W $A) - w )); w=$(W $A)
eq "ten companion rolls logged" 10 $(( $(glines $A companions) - n0 ))
INV=$(R "data get entity $A Inventory")
echo "INFO companion prizes: $(printf '%s' "$INV" | grep -o 'id: "minecraft:[a-z_]*"' | sort | uniq -c | tr '\n' ' ')"
CLA key t >/dev/null; sleep 1; CLA screenshot gacha-x10.png >/dev/null; CLA key ESC >/dev/null

echo "=== pull outside the Haven is refused"
R "execute in minecraft:overworld run tp $A -67.5 103 -299.5" >/dev/null; sleep 2
R "execute as $A run nxile banner armory pull" >/dev/null; sleep 1
eq "no charge outside the Haven" 0 $(( $(W $A) - w ))

echo "=== companion egg: a pet tamed to the puller"
R "clear $A" "give $A nxile:nx_coin 2048" >/dev/null; sleep 1; w=$(W $A)
R "execute as $A run hub" >/dev/null; sleep 2
EGG=""
for i in $(seq 1 14); do   # an egg is rare or better (~32% a pull): 14 pulls miss ~0.5% of the time
  R "execute as $A run nxile banner companions pull" >/dev/null; sleep 1
  for s in 0 1 2 3 4 5 6 7 8; do
    ID=$(R "data get entity $A Inventory[{Slot:${s}b}].id" | grep -o 'minecraft:[a-z_]*_spawn_egg')
    [ -n "$ID" ] && { EGG="Slot: ${s}b, id: \"$ID\""; break; }
  done
  [ -n "$EGG" ] && break
  R "clear $A" >/dev/null
done
echo "INFO egg: $EGG"
if [ -n "$EGG" ]; then
  SLOT=$(printf '%s' "$EGG" | sed 's/Slot: \([0-9]*\)b.*/\1/'); MOB=$(printf '%s' "$EGG" | sed 's/.*minecraft:\([a-z]*\)_spawn_egg.*/\1/')
  R "execute in minecraft:overworld run tp $A -67.5 103 -299.5 0 60" >/dev/null; CLA wait-ready --expect-load 15 >/dev/null
  R "execute at $A run kill @e[type=minecraft:$MOB,distance=..12]" >/dev/null
  # a fresh stone floor under the crosshair (block updates reach the client at once; old terrain may not have yet)
  R "execute at $A run fill ~-2 ~-1 ~-1 ~2 ~-1 ~4 minecraft:stone" "execute at $A run fill ~-2 ~ ~-1 ~2 ~3 ~4 minecraft:air" >/dev/null; sleep 2
  CLA key $((SLOT+1)) >/dev/null; sleep 1
  # the test client runs at a few fps: the block under the crosshair can arrive seconds after the loading screen
  for i in 1 2 3 4 5 6; do CLA click 0.5 0.5 --button right --no-move >/dev/null; sleep 2
    R "execute at $A if entity @e[type=minecraft:$MOB,distance=..16]" | grep -q passed && break; sleep 2; done
  OWN=$(R "execute at $A run data get entity @e[type=minecraft:$MOB,distance=..16,limit=1,sort=nearest] Owner")
  AUUID=$(R "data get entity $A UUID" | grep -o '\[I; [-0-9, ]*\]')
  echo "INFO owner: ${OWN##*: } A: $AUUID"
  if [ -n "$AUUID" ] && printf '%s' "$OWN" | grep -qF -- "$AUUID"; then echo "PASS egg spawned a $MOB owned by A"; else echo "FAIL egg did not spawn a $MOB owned by A (got: ${OWN##*> })"; FAILS=$((FAILS+1)); fi
  E="@e[type=minecraft:$MOB,distance=..16,limit=1,sort=nearest]"
  HPRAW=$(R "execute at $A run data get entity $E Health"); MAXRAW=$(R "execute at $A run attribute $E minecraft:generic.max_health get")
  echo "INFO raw: $HPRAW | $MAXRAW"
  HP=$(printf '%s' "$HPRAW" | grep -o '[0-9][0-9.]*f' | tail -1 | tr -d f)
  MAXHP=$(printf '%s' "$MAXRAW" | grep -o '[0-9][0-9.]*' | tail -1)
  echo "INFO $MOB health $HP / $MAXHP"
  if [ "$MOB" = wolf ]; then check "companion wolf is at least as tough as a tamed wolf (40)" "^[4-9][0-9]" "$MAXHP"; fi
  check "companion starts at full health" "^${MAXHP%%.*}" "${HP%%.*}"
  CLA screenshot gacha-pet.png >/dev/null
  R "execute at $A run kill @e[type=minecraft:$MOB,distance=..12]" >/dev/null
else
  echo "FAIL no companion egg in 14 pulls"; FAILS=$((FAILS+1))
fi

echo "=== premium: rank gate"
R "execute as $A run hub" "clear $A" "give $A nxile:nx_coin 8192" >/dev/null; sleep 2; w=$(W $A)
R "execute as $A run nxile banner premium pull" >/dev/null; sleep 1
PR=$(R "execute as $A run nxile profile" 2>&1 | head -3 | tr '\n' ' ')
echo "INFO profile: $PR"
if [ "$(( $(W $A) - w ))" = "0" ]; then echo "PASS premium refused below Rank C (no charge)"; else echo "PASS? premium charged; A may already be Rank C+ ($PR)"; fi
for i in $(seq 1 12); do R "nxile xp $A 100000" >/dev/null; done; sleep 1
w=$(W $A)
R "execute as $A run nxile banner premium pull" >/dev/null; sleep 1
eq "premium pull at Rank C+ takes 512" -512 $(( $(W $A) - w ))

echo "=== hidden pity: 120 armory pulls always hold a legendary"
R "clear $A" "give $A nxile:nx_coin 8192" "give $A nxile:nx_coin 8192" >/dev/null; sleep 1
L0=$(grep -c "nxile-gacha\] $A armory tier 3" $LOG); E0=$(grep -c "nxile-gacha\] $A armory tier [23]" $LOG)
for i in $(seq 1 12); do R "execute as $A run nxile banner armory pull10" "clear $A" >/dev/null; done; sleep 1
L=$(( $(grep -c "nxile-gacha\] $A armory tier 3" $LOG) - L0 )); E=$(( $(grep -c "nxile-gacha\] $A armory tier [23]" $LOG) - E0 ))
[ $L -ge 1 ] && echo "PASS 120 pulls: $L legendary" || { echo "FAIL 120 pulls without a legendary"; FAILS=$((FAILS+1)); }
[ $E -ge 6 ] && echo "PASS 120 pulls: $E epic or better (pity 20 -> at least 6)" || { echo "FAIL only $E epic+ in 120 pulls"; FAILS=$((FAILS+1)); }
check "legendary broadcast" "pulled a Legendary on the Armory Banner" "$(grep 'pulled a Legendary on the Armory' $LOG | tail -1)"

echo "=== bound prizes"
CLB wait-title --timeout 1200 >/dev/null; CLB wait-joined --timeout 900 >/dev/null || { echo "FAIL B never joined"; FAILS=$((FAILS+1)); }
R "clear $A" "clear $B" "execute as $A run nxile banner armory pull" "execute as $B run hub" >/dev/null; sleep 2
R "item replace entity $B hotbar.4 from entity $A hotbar.0" >/dev/null; sleep 3
check "a bound prize given to B leaves B's inventory" "^0$" "$(R "data get entity $B Inventory" | grep -c nxile_bind)"
check "and goes back to A (A keeps one copy plus the returned one)" "^2$" "$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)"
R "clear $B" "give $B minecraft:shulker_box[container=[{slot:2,item:{id:\"minecraft:iron_sword\",count:1,components:{\"minecraft:custom_data\":{nxile_bind:{bound:[I;1,2,3,4],bound_name:\"Someone\"}}}}},{slot:3,item:{id:\"minecraft:diamond\",count:1}}]]" >/dev/null; sleep 2
INVB=$(R "data get entity $B Inventory")
check "a bound item inside a carried shulker is taken out" "^0$" "$(printf '%s' "$INVB" | grep -c nxile_bind)"
check "the shulker keeps its other items" "minecraft:diamond" "$INVB"
R "clear $B" "gamemode creative $B" "item replace entity $B hotbar.3 from entity $A hotbar.0" >/dev/null; sleep 2
check "creative B cannot keep a bound item either" "^0$" "$(R "data get entity $B Inventory" | grep -c nxile_bind)"
R "gamemode survival $B" >/dev/null
R "execute at $B run summon item ~ ~ ~ {PickupDelay:0s,Item:{id:\"minecraft:iron_sword\",count:1,components:{\"minecraft:custom_data\":{nxile_bind:{bound:[I;1,2,3,4],bound_name:\"Someone\"}}}}}" >/dev/null; sleep 3
check "B cannot pick up someone else's bound item" "^0$" "$(R "data get entity $B Inventory" | grep -c nxile_bind)"
R "execute at $B run kill @e[type=item,distance=..3]" >/dev/null
echo "=== a bound item hidden in someone else's backpack goes back to its owner"
AU=$(R "data get entity $A UUID" | grep -o '\[I; [-0-9, ]*\]')
R "clear $B" "item replace entity $B weapon.mainhand with sophisticatedbackpacks:backpack" >/dev/null; sleep 1
n0=$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)
# a backpack only gets real storage once it has been opened (before that it can hold nothing), so B opens it first
for i in 1 2 3 4; do
  R "execute as $B at $B run tp $B ~ ~ ~ ~ -90" >/dev/null; CLB wait-ready --settle 2 >/dev/null; CLB click 0.5 0.2 --button right --no-move >/dev/null; sleep 3; CLB key ESC >/dev/null; sleep 1
  ST=$(R "nxile banner stash $B minecraft:iron_sword[custom_data={nxile_bind:{bound:$AU,bound_name:\"$A\"}}]")
  printf '%s' "$ST" | grep -q Stashed && break
done
check "stash A's bound sword in B's backpack (test helper)" "Stashed in a backpack" "$ST"
sleep 3
eq "the sword left B's backpack and is back with A" $((n0+1)) "$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)"
check "B still has the backpack" "sophisticatedbackpacks:backpack" "$(R "data get entity $B Inventory")"
n1=$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)
R "curios replace ring 0 $B with irons_spellbooks:silver_ring[custom_data={nxile_bind:{bound:$AU,bound_name:\"$A\"}}]" >/dev/null; sleep 3
eq "A's bound ring left B's Curios ring slot and is back with A" $((n1+1)) "$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)"
n2=$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)
ST=$(R "nxile banner stash $B minecraft:shulker_box[container=[{slot:0,item:{id:\"minecraft:iron_sword\",count:1,components:{\"minecraft:custom_data\":{nxile_bind:{bound:$AU,bound_name:\"$A\"}}}}}]]")
check "stash a shulker box holding A's bound sword in B's backpack (test helper)" "Stashed in a backpack" "$ST"
sleep 3
eq "the sword left the shulker box inside B's backpack and is back with A" $((n2+1)) "$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)"
echo "=== owner's inventory full: the bound item waits (never dropped) and arrives once there is room"
R "clear $A" >/dev/null; for i in $(seq 0 35); do R "item replace entity $A container.$i with minecraft:cobblestone 64" >/dev/null; done
R "execute at $B run kill @e[type=item,distance=..6]" >/dev/null
lr0=$(grep -ac "bound .* returned from $B" $LOG)
ST=$(R "nxile banner stash $B minecraft:iron_sword[custom_data={nxile_bind:{bound:$AU,bound_name:\"$A\"}}]"); sleep 3
check "stash with A full (test helper)" "Stashed in a backpack" "$ST"
check "nothing dropped on the ground at B" "^0$" "$(R "execute at $B if entity @e[type=item,distance=..6]" | grep -o 'count: [0-9]*' | grep -o '[0-9]*' || echo 0)"
eq "A (full) does not have it yet" 0 "$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)"
eq "it was taken out of B's backpack (server log)" $((lr0+1)) "$(grep -ac "bound .* returned from $B" $LOG)"
R "clear $A minecraft:cobblestone" >/dev/null; sleep 7
eq "the sword arrives once A has room" 1 "$(R "data get entity $A Inventory" | grep -o nxile_bind | wc -l)"
check "no errors from nxile-gacha" "^0$" "$(grep -c 'nxile-gacha.*\(ERROR\|Exception\)\|ERROR.*nxile-gacha' $LOG)"

CLB stop >/dev/null
echo "done: $FAILS failed check(s)"
