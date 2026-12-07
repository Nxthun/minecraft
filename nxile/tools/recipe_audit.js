// Test-server only (never shipped in the pack): `/nxaudit` writes one line per loaded recipe to
// logs/kubejs/server.log as "NXAUDIT <json>"; tools/recipe_audit.py reads them and reports problems.
const BR = Java.loadClass('net.minecraft.core.registries.BuiltInRegistries')

ServerEvents.commandRegistry(event => {
  const { commands: Commands } = event
  event.register(Commands.literal('nxaudit').requires(s => s.hasPermission(2)).executes(ctx => {
    try { return audit(ctx) } catch (e) { console.error('nxaudit failed: ' + e); throw e }
  }))
})

// KubeJS hides Ingredient.getItems(); its own wrappers differ between builds, so try them in turn
function stacks(ing) {
  var tries = [() => ing.getStackArray(), () => ing.kjs$getStackArray(), () => ing.getStacks().toArray(), () => ing.kjs$getStacks().toArray()]
  for (var t = 0; t < tries.length; t++) {
    try { var a = tries[t](); if (a != null) return a } catch (e) {}
  }
  throw new Error('no way to list the items of ' + ing)
}

function audit(ctx) {
    var server = ctx.source.server
    var ra = server.registryAccess()
    var itemId = st => String(BR.ITEM.getKey(st.getItem()))
    var n = 0, bad = 0
    var all = server.getRecipeManager().getRecipes().iterator()
    while (all.hasNext()) {
      var h = all.next()
      var o = { id: String(h.id()) }
      try {
        var r = h.value()
        o.type = String(BR.RECIPE_TYPE.getKey(r.getType()))
        o.ser = String(BR.RECIPE_SERIALIZER.getKey(r.getSerializer()))
        try { o.special = !!r.isSpecial() } catch (e) {}
        try { var out = r.getResultItem(ra); o.out = out.isEmpty() ? '' : itemId(out); o.n = out.getCount() } catch (e) { o.out = '?' }
        try { o.w = r.getWidth(); o.h = r.getHeight() } catch (e) {}
        o.ing = []
        try {
          var ings = r.getIngredients().iterator()
          while (ings.hasNext()) {
            var ing = ings.next()
            if (ing.isEmpty()) { o.ing.push(null); continue }
            var items = stacks(ing), ids = []
            for (var i = 0; i < items.length && i < 48; i++) ids.push(itemId(items[i]))
            o.ing.push({ k: items.length, i: ids })
          }
        } catch (e) { o.ingErr = String(e) }
      } catch (e) { o.err = String(e); bad++ }
      console.info('NXAUDIT ' + JSON.stringify(o))
      n++
    }
    ctx.source.sendSystemMessage(Text.of(`nxaudit: ${n} recipes, ${bad} unreadable`))
    return 1
}
