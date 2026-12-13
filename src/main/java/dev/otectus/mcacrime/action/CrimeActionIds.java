package dev.otectus.mcacrime.action;

import dev.otectus.mcacrime.McaCrime;
import net.minecraft.resources.ResourceLocation;

public final class CrimeActionIds {
    public static final ResourceLocation MUG = McaCrime.id("mug");
    public static final ResourceLocation RESTRAIN = McaCrime.id("restrain");
    public static final ResourceLocation ESCAPE = McaCrime.id("escape");
    public static final ResourceLocation CALL_FOR_HELP = McaCrime.id("call_for_help");
    public static final ResourceLocation RANSOM = McaCrime.id("ransom");
    public static final ResourceLocation PAY_RANSOM = McaCrime.id("pay_ransom");
    public static final ResourceLocation SETTLE_CASE = McaCrime.id("settle_case");
    public static final ResourceLocation SURRENDER = McaCrime.id("surrender");
    public static final ResourceLocation APOLOGIZE = McaCrime.id("apologize");
    public static final ResourceLocation RELEASE_CAPTIVE = McaCrime.id("release_captive");
    public static final ResourceLocation RESCUE = McaCrime.id("rescue");
    public static final ResourceLocation BAIL = McaCrime.id("bail");
    public static final ResourceLocation FENCE_TRADE = McaCrime.id("fence_trade");
    public static final ResourceLocation ASK_LOOKOUT = McaCrime.id("ask_lookout");
    public static final ResourceLocation ASK_DISTRACTION = McaCrime.id("ask_distraction");
    public static final ResourceLocation ASK_ESCAPE_HELP = McaCrime.id("ask_escape_help");
    public static final ResourceLocation PAY_BAIL = McaCrime.id("pay_bail");
    public static final ResourceLocation CIVIC_SERVICE = McaCrime.id("civic_service");
    public static final ResourceLocation REPORT_CRIME = McaCrime.id("report_crime");
    public static final ResourceLocation FRISK = McaCrime.id("frisk");
    /** A village ruler's royal decree, handed to a guard or court officer of their capital (0.7.8). */
    public static final ResourceLocation ROYAL_DECREE = McaCrime.id("royal_decree");
    /** 0.8.0 review G: the player guard service's actions on a village guard or a witness. */
    public static final ResourceLocation GUARD_ENLIST = McaCrime.id("guard_enlist");
    public static final ResourceLocation GUARD_HANDOVER = McaCrime.id("guard_handover");
    public static final ResourceLocation GUARD_INTERVIEW = McaCrime.id("guard_interview");
    public static final ResourceLocation INSPECT_CASES = McaCrime.id("inspect_cases");

    private CrimeActionIds() {}
}
