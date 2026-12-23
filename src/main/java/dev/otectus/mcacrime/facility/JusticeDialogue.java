package dev.otectus.mcacrime.facility;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.otectus.mcacrime.McaCrimeConfig;
import dev.otectus.mcacrime.compat.McaCompat;
import dev.otectus.mcacrime.compat.MobCompatibilityBridge;
import net.minecraft.world.entity.Mob;
import dev.otectus.mcacrime.job.CriminalProfessions;
import dev.otectus.mcacrime.state.world.CrimeWorldData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;

import java.util.UUID;

public final class JusticeDialogue {
    private JusticeDialogue() {}

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("justice").executes(ctx -> talk(ctx.getSource().getPlayerOrException(), null))
                .then(Commands.argument("speaker", UuidArgument.uuid())
                        .executes(ctx -> talk(ctx.getSource().getPlayerOrException(), UuidArgument.getUuid(ctx, "speaker"))));
    }

    private static boolean available(ServerPlayer player, Mob speaker) {
        return speaker.isAlive() && !speaker.isBaby()
                && player.distanceToSqr(speaker) <= 36 && player.hasLineOfSight(speaker)
                && !speaker.isNoAi() && McaCompat.getActiveAttackTarget(speaker).isEmpty()
                && !CrimeWorldData.get(player.serverLevel().getServer()).isCaptive(speaker.getUUID())
                && (speaker instanceof Villager && McaCompat.isMcaVillager(speaker)
                    && McaCompat.isAdultVillager(speaker) && MobCompatibilityBridge.availableResident(speaker)
                    || MobCompatibilityBridge.activeOfficer(speaker));
    }

    private static void link(MutableComponent line, String key, String command) {
        line.append(" ").append(Component.translatable(key).withStyle(style ->
                style.withUnderlined(true).withColor(net.minecraft.ChatFormatting.GOLD).withClickEvent(
                        new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/crime " + command))));
    }

    private static int talk(ServerPlayer actor, UUID id) {
        if (actor.isSpectator() || !actor.isAlive()) return 0;
        var level = actor.serverLevel();
        var target = id == null ? level.getEntitiesOfClass(Mob.class, actor.getBoundingBox().inflate(6),
                v -> available(actor, v) && actor.getLookAngle().dot(v.getEyePosition().subtract(actor.getEyePosition())
                        .normalize()) > 0.94).stream().min(java.util.Comparator.comparingDouble(actor::distanceToSqr))
                .orElse(null) : level.getEntity(id);
        if (!(target instanceof Mob speaker) || !available(actor, speaker)) {
            actor.sendSystemMessage(Component.translatable("mcacrime.justice.away"));
            return 0;
        }
        boolean jailer = speaker instanceof Villager && McaCompat.getProfessionId(speaker).filter(CriminalProfessions.JAILER_ID::equals).isPresent();
        boolean guard = MobCompatibilityBridge.activeOfficer(speaker) || speaker instanceof Villager && McaCompat.isGuard(speaker);
        boolean friend = speaker instanceof Villager resident && PrisonVisits.canHelp(actor, resident);
        String role = jailer ? "jailer" : guard ? "guard" : friend ? "friend" : "resident";
        var line = Component.translatable("mcacrime.justice." + role, speaker.getDisplayName());
        link(line, "mcacrime.justice.status", "status");
        var config = McaCrimeConfig.COMMON;
        if ((guard || jailer || friend) && (PrisonBailService.enabled()
                || PrisonRecords.of(level.getServer()).released(actor.getUUID()) != null))
            link(line, "mcacrime.bail.menu", "bail");
        if (config.prisonVisits.get()) link(line, "gui.mcacrime.cases.visit", "visit");
        if (config.casePetitions.get()) link(line, "gui.mcacrime.cases.petition", "petition");
        if (friend && config.fineHelp.get() && config.familyFineLimit.get() > 0)
            link(line, "mcacrime.justice.help", "helpfine family " + speaker.getUUID());
        actor.sendSystemMessage(line);
        return 1;
    }
}
