package dev.otectus.mcacrime.gameplay;

import dev.otectus.mcacrime.McaCrime;
import dev.otectus.mcaquests.state.ActiveQuest;
import dev.otectus.mcaquests.state.QuestCapabilities;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;
import java.util.function.IntSupplier;

/** Seed a real active copy to isolate server signal delivery from the randomized offer UI. */
final class PrisonQuestChecks {
    static IntSupplier seed(ServerPlayer player, String name) {
        var giver = name.equals("service") ? McaCrime.id("jailer") : ResourceLocation.tryParse("mca:guard");
        var copy = ActiveQuest.create(McaCrime.id("prison_" + name), UUID.randomUUID(), Component.literal("QA"),
                giver, player.level().dimension().location(), player.level().getGameTime(), 1, null);
        QuestCapabilities.get(player).orElseThrow().add(copy);
        return () -> copy.progress(0).count();
    }
}
