package io.github.cylear.hoshimi.localify.hairpacks


/** Which hair or outfit a pack replaces. Pure rules, shared by the UI and [HairPackStore]. */
object HairPackRules {
    /** Another enabled pack already replaces [asset] (a game file name, reported by its asset). */
    data class Conflict(val asset: String, val pack: InstalledHairPack)

    /**
     * Suggested assignment for a target: the main model on the target itself and the accessory
     * models, in order, on its accessory hairs. Accessory hairs without a model stay original.
     * Outfit packs have nothing to assign.
     */
    fun defaultSlots(pack: InstalledHairPack, target: String, catalog: HairCatalog): Map<String, String> {
        if (pack.type == HairPackType.OUTFIT) return emptyMap()
        val accessories = catalog.accessories(target).map { it.asset }
        return mapOf(target to pack.mainModel.id) + accessories.zip(pack.accessoryModels.map { it.id })
    }

    /**
     * Puts [modelId] (null = original) on one hair. A model has at most one target, so it is taken
     * off the hair that used it before.
     */
    fun withSlot(slots: Map<String, String>, asset: String, modelId: String?): Map<String, String> {
        val others = slots.filter { (key, value) -> key != asset && value != modelId }
        return if (modelId == null) others else others + (asset to modelId)
    }

    fun isValid(pack: InstalledHairPack, target: String?, slots: Map<String, String>, catalog: HairCatalog): Boolean {
        if (pack.type == HairPackType.OUTFIT) {
            if (target == null || catalog.outfit(pack.character, target) == null) return false
            return slots.isEmpty()
        }
        if (target == null || catalog.target(pack.character, target) == null) return false
        val accessories = catalog.accessories(target).map { it.asset }
        val targetModel = pack.model(slots[target]) ?: return false
        // With accessory hairs the target itself always gets the main model.
        if (accessories.isNotEmpty() && targetModel.role != HairModelRole.MAIN) return false
        return slots.keys.all { it == target || it in accessories } &&
            slots.values.all { pack.model(it) != null } &&
            slots.values.toSet().size == slots.size
    }

    /** First game file of [pack] that another enabled pack already claims. */
    fun findConflict(pack: InstalledHairPack, packs: List<InstalledHairPack>, catalog: HairCatalog): Conflict? {
        val outputs = HairPackFileList.outputs(pack, catalog)
        if (outputs.isEmpty()) return null
        for (other in packs) {
            if (other.id == pack.id || !other.enabled) continue
            val claimed = HairPackFileList.outputs(other, catalog).mapTo(HashSet()) { it.path }
            outputs.firstOrNull { it.path in claimed }?.let { return Conflict(it.asset, other) }
        }
        return null
    }

    /**
     * Carries the assignment of [old] over to its replacement [new]. Accessory hairs whose model is
     * gone go back to original; when the target itself is no longer valid nothing is kept.
     */
    fun carryOver(old: InstalledHairPack, new: InstalledHairPack, catalog: HairCatalog): InstalledHairPack {
        val slots = old.slots.filter { (asset, modelId) ->
            new.model(modelId) != null &&
                (asset == old.target || catalog.accessories(old.target ?: "").any { it.asset == asset })
        }
        if (!isValid(new, old.target, slots, catalog)) {
            return new.copy(enabled = false, target = null, slots = emptyMap())
        }
        return new.copy(enabled = old.enabled, target = old.target, slots = slots)
    }
}
