package dev.otectus.mcacrime.crime.type;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.resources.ResourceLocation;

/** The built-in crime-type ids — one source of truth for the classifier, builtins, and shipped JSON. */
public final class CrimeIds {

    public static final ResourceLocation HARM_VILLAGER = new ResourceLocation(McaCrime.MOD_ID, "harm_villager");
    public static final ResourceLocation KILL_VILLAGER = new ResourceLocation(McaCrime.MOD_ID, "kill_villager");
    public static final ResourceLocation ASSAULT_GUARD = new ResourceLocation(McaCrime.MOD_ID, "assault_guard");
    /**
     * Killing a guard is one of the four default murder charges.
     *
     * <p>Its own id rather than a victim-class test at sentencing time, because everything downstream
     * keys off the crime id: the ledger row, the dossier line, the witness rules, the warrant, the
     * bounty, the companion incident mapping and any datapack that wants to reweigh it. Reusing
     * {@link #KILL_VILLAGER} would leave every one of them reading "killed a villager".
     */
    public static final ResourceLocation KILL_GUARD = new ResourceLocation(McaCrime.MOD_ID, "kill_guard");
    /**
     * 1.0.1 §3: killing a dispatched bounty guard. Separate from {@link #KILL_GUARD} so the default
     * outcome applies Heat and adverse Karma without triggering accidental capital punishment, while
     * remaining targetable via {@code sentencing.capitalPunishment.crimeWhitelist} and {@code lawOverrides}.
     */
    public static final ResourceLocation KILL_BOUNTY_GUARD =
            new ResourceLocation(McaCrime.MOD_ID, "kill_bounty_guard");
    public static final ResourceLocation JAILBREAK = new ResourceLocation(McaCrime.MOD_ID, "jailbreak");
    /** Phase 4: taking an entity into unlawful captivity (spec §8). */
    public static final ResourceLocation KIDNAP = new ResourceLocation(McaCrime.MOD_ID, "kidnap");
    /** Phase 4: a successful mugging/robbery of a villager (spec §8.6). */
    public static final ResourceLocation THEFT = new ResourceLocation(McaCrime.MOD_ID, "theft");
    /** Phase 4: a mugging that turned lethal — heavier than a plain kill to favor robbery over murder (§8.6). */
    public static final ResourceLocation MUGGING_MURDER = new ResourceLocation(McaCrime.MOD_ID, "mugging_murder");
    /** A ransom demand/settlement linked to an existing kidnapping, not a duplicate kidnapping. */
    public static final ResourceLocation EXTORTION = new ResourceLocation(McaCrime.MOD_ID, "extortion");
    /**
     * 0.5.1: a thief robbing a player. Distinct from {@link #THEFT}, which is a player stealing from a
     * villager, because the offender is an NPC and the two are read by different subsystems.
     */
    public static final ResourceLocation MUGGING = new ResourceLocation(McaCrime.MOD_ID, "mugging");
    /** 0.5.1: a mugging a guard, a drawn weapon or a dead thief stopped before any property moved. */
    public static final ResourceLocation ATTEMPTED_MUGGING =
            new ResourceLocation(McaCrime.MOD_ID, "attempted_mugging");
    /** Harming another player, recorded only when {@code pvpCountsAsCrime} is enabled. */
    public static final ResourceLocation ASSAULT_PLAYER = new ResourceLocation(McaCrime.MOD_ID, "assault_player");
    /** Killing another player, recorded only when {@code pvpCountsAsCrime} is enabled. */
    public static final ResourceLocation MURDER_PLAYER = new ResourceLocation(McaCrime.MOD_ID, "murder_player");
    /** 0.7.0: carrying an item the operator's contraband list forbids, found by a guard's search. */
    public static final ResourceLocation POSSESS_CONTRABAND =
            new ResourceLocation(McaCrime.MOD_ID, "possess_contraband");
    /** 0.7.0: a villager who helped a player commit a crime, charged individually for the help. */
    public static final ResourceLocation AIDING_A_CRIMINAL =
            new ResourceLocation(McaCrime.MOD_ID, "aiding_a_criminal");
    /**
     * 0.8.0 review D2: picking, bypassing or breaching somebody else's lock without authority. One per
     * operation; its stage (attempt, bypass, breach) is context, not a second charge.
     */
    public static final ResourceLocation LOCK_TAMPERING = new ResourceLocation(McaCrime.MOD_ID, "lock_tampering");

    private CrimeIds() {
    }
}
