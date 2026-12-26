package io.github.cylear.hoshimi.localify.hairpacks

import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.catalog
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.installed
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.installedChibi
import io.github.cylear.hoshimi.localify.hairpacks.HairPackTestData.installedOutfit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


class HairPackRulesTest {
    private val fancy = "tst-hair-10"

    @Test
    fun prefillsAccessoriesInOrder() {
        assertEquals(mapOf(fancy to "main", "tst-hair-11" to "acc-1", "tst-hair-12" to "acc-2"),
            HairPackRules.defaultSlots(installed("a"), fancy, catalog))
        // More models than accessory hairs: the rest is unused.
        assertEquals(setOf("main", "acc-1", "acc-2", "acc-3"),
            HairPackRules.defaultSlots(installed("a", accessories = 4), fancy, catalog).values.toSet())
        assertEquals(mapOf("tst-hair-00" to "main"),
            HairPackRules.defaultSlots(installed("a"), "tst-hair-00", catalog))
    }

    @Test
    fun aModelHasOneTargetAtMost() {
        val slots = HairPackRules.defaultSlots(installed("a"), fancy, catalog)
        assertEquals(mapOf(fancy to "main", "tst-hair-12" to "acc-1"),
            HairPackRules.withSlot(slots, "tst-hair-12", "acc-1"))
        assertEquals(mapOf(fancy to "main", "tst-hair-12" to "acc-2"),
            HairPackRules.withSlot(slots, "tst-hair-11", null))
    }

    @Test
    fun validatesAssignments() {
        val pack = installed("a")
        fun valid(target: String?, vararg slots: Pair<String, String>) =
            HairPackRules.isValid(pack, target, mapOf(*slots), catalog)
        assertTrue(valid(fancy, fancy to "main"))
        assertTrue(valid(fancy, fancy to "main", "tst-hair-13" to "acc-2"))
        assertTrue(valid("tst-hair-00", "tst-hair-00" to "acc-1"))
        assertTrue(valid("tst-cost-00", "tst-cost-00" to "main"))

        assertFalse(valid(null))
        assertFalse(valid(fancy))
        assertFalse(valid(fancy, fancy to "acc-1"))
        assertFalse(valid(fancy, fancy to "main", "tst-hair-11" to "main"))
        assertFalse(valid(fancy, fancy to "main", "tst-hair-00" to "acc-1"))
        assertFalse(valid("tst-hair-00", "tst-hair-00" to "missing"))
        assertFalse(valid("tst-hair-11", "tst-hair-11" to "acc-1"))
        assertFalse(valid("abc-hair-00", "abc-hair-00" to "main"))
    }

    @Test
    fun findsConflictsWithEnabledPacksOnly() {
        val pack = installed("a", mapOf(fancy to "main", "tst-hair-11" to "acc-1"))
        val off = installed("b", mapOf(fancy to "main"))
        val other = installed("c", mapOf("tst-hair-00" to "main"), enabled = true)
        assertNull(HairPackRules.findConflict(pack, listOf(pack.copy(enabled = true), off, other), catalog))

        val on = off.copy(enabled = true)
        assertEquals(HairPackRules.Conflict(fancy, on), HairPackRules.findConflict(pack, listOf(pack, other, on), catalog))

        // Neither an invalid pack nor an invalid candidate occupies game files.
        val invalid = installed("d", mapOf(fancy to "main"), enabled = true).copy(character = "abc")
        assertNull(HairPackRules.findConflict(pack, listOf(pack, invalid), catalog))
        assertNull(HairPackRules.findConflict(pack.copy(enabled = true, target = "tst-hair-11"), listOf(other, on), catalog))
    }

    @Test
    fun outfitAssignmentsHaveASingleTargetAndNoSlots() {
        val pack = installedOutfit("a")
        assertTrue(HairPackRules.defaultSlots(pack, "tst-cos-00", catalog).isEmpty())
        assertTrue(HairPackRules.isValid(pack, "tst-cos-00", emptyMap(), catalog))
        assertTrue(HairPackRules.isValid(pack, "tst-cos-01", emptyMap(), catalog))
        assertFalse(HairPackRules.isValid(pack, null, emptyMap(), catalog))
        assertFalse(HairPackRules.isValid(pack, "tst-cos-00", mapOf("tst-cos-00" to "body"), catalog))
        // Hair assets, unknown costumes and another character's costume are not outfit targets.
        assertFalse(HairPackRules.isValid(pack, "tst-hair-00", emptyMap(), catalog))
        assertFalse(HairPackRules.isValid(pack, "tst-hair-10", emptyMap(), catalog))
        assertFalse(HairPackRules.isValid(pack, "tst-cos-99", emptyMap(), catalog))
        assertFalse(HairPackRules.isValid(pack, "abc-cos-00", emptyMap(), catalog))
        // The target stored in slots is still checked for hair packs.
        assertTrue(HairPackRules.isValid(installedChibi("c"), fancy, mapOf(fancy to "main"), catalog))
    }

    @Test
    fun outfitAndHairConflictsCompareFinalGameFiles() {
        // Outfit pack for tst-cos-01: body tst-cost-00, icon tst-cos-icon-01, hair tst-hair-10.
        val outfit = installedOutfit("o", target = "tst-cos-01", enabled = true)
        val hair = installed("h", mapOf(fancy to "main"), enabled = true)
        assertEquals(HairPackRules.Conflict("tst-hair-10", hair),
            HairPackRules.findConflict(outfit, listOf(outfit, hair), catalog))
        assertEquals(HairPackRules.Conflict("tst-hair-10", outfit),
            HairPackRules.findConflict(hair, listOf(outfit, hair), catalog))
        // A pack switched off does not conflict.
        assertNull(HairPackRules.findConflict(outfit, listOf(outfit, hair.copy(enabled = false)), catalog))
        assertNull(HairPackRules.findConflict(hair, listOf(outfit.copy(enabled = false), hair), catalog))

        // tst-cos-00 shares its default hair: the outfit does not claim tst-hair-00.
        val shared = installedOutfit("s", target = "tst-cos-00", enabled = true)
        val sharedHair = installed("h0", mapOf("tst-hair-00" to "main"), enabled = true)
        assertNull(HairPackRules.findConflict(shared, listOf(shared, sharedHair), catalog))
        assertNull(HairPackRules.findConflict(sharedHair, listOf(shared, sharedHair), catalog))

        // Two costumes that share a body claim the same body file.
        val other = installedOutfit("p", target = "tst-cos-02", enabled = true)
        assertEquals(HairPackRules.Conflict("tst-cost-00", other),
            HairPackRules.findConflict(shared, listOf(shared, other), catalog))
    }

    @Test
    fun chibiFilesConflictWithOtherEnabledPacks() {
        val chibi = installedChibi("a", target = "tst-hair-10", chibiTarget = "tst-hair-10", enabled = true)
        val hair = installed("b", mapOf("tst-hair-10" to "main"), enabled = true)
        assertEquals(HairPackRules.Conflict("tst-hair-10", hair),
            HairPackRules.findConflict(chibi, listOf(chibi, hair), catalog))
        // Inactive chibi files are not claimed.
        val inactive = chibi.copy(target = "tst-hair-00", slots = mapOf("tst-hair-00" to "main"))
        assertNull(HairPackRules.findConflict(inactive, listOf(inactive, hair), catalog))
    }

    @Test
    fun outfitsThatOnlyShareTheChibiConflict() {
        val outfit = installedOutfit("a", target = "tst-cos-02", enabled = true, withChibi = true)
        val other = installedOutfit("b", target = "abc-cos-00", enabled = true, withChibi = true, character = "abc")
        assertEquals(HairPackRules.Conflict("tst-sd-02", other),
            HairPackRules.findConflict(outfit, listOf(outfit, other), catalog))
        assertTrue(outfit.isChibiShared(catalog))
        assertFalse(outfit.copy(target = "tst-cos-01").isChibiShared(catalog))
        // Without a chibi in both packs nothing is shared.
        val plain = other.copy(chibi = null)
        assertNull(HairPackRules.findConflict(outfit, listOf(outfit, plain), catalog))
        assertFalse(plain.isChibiShared(catalog))
    }

    @Test
    fun carriesOverWhatIsStillValid() {
        val old = installed("a", mapOf(fancy to "main", "tst-hair-11" to "acc-1", "tst-hair-12" to "acc-2"), enabled = true)
        val fewer = HairPackRules.carryOver(old, installed("a", accessories = 1), catalog)
        assertEquals(mapOf(fancy to "main", "tst-hair-11" to "acc-1"), fewer.slots)
        assertEquals(fancy, fewer.target)
        assertTrue(fewer.enabled)

        val otherCharacter = HairPackRules.carryOver(old, installed("a").copy(character = "abc"), catalog)
        assertNull(otherCharacter.target)
        assertTrue(otherCharacter.slots.isEmpty())
        assertFalse(otherCharacter.enabled)
    }
}
