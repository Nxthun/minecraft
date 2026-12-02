// NxEterna: tags that one missing entry breaks. When a tag names something that does not exist, the game drops the
// WHOLE tag ("Couldn't load tag ... missing following references"). Taking the dead entry out brings the tag back.
//  - minecraft:enchantable/equippable: Darker Magic lists darkermagic:whispers_staff, which it does not register.
//    With the tag gone, Curse of Binding had no valid items and c:enchantables (which includes this tag) was gone too.
//  - arts_and_crafts:soapstone_can_generate_in: Nature's Spirit's add-on data lists the biome newworld:wooded_meadow
//    of a mod this pack does not have, so soapstone generated nowhere.
ServerEvents.tags('item', event => {
  event.remove('minecraft:enchantable/equippable', 'darkermagic:whispers_staff')
})
ServerEvents.tags('worldgen/biome', event => {
  event.remove('arts_and_crafts:soapstone_can_generate_in', 'newworld:wooded_meadow')
})
