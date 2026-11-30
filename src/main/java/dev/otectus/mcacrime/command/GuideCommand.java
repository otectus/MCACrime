package dev.otectus.mcacrime.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.otectus.mcacrime.help.CrimeHelpPages;
import dev.otectus.mcacrime.help.CrimeHelpTopic;
import dev.otectus.mcacrime.help.GuideChapter;
import dev.otectus.mcacrime.help.GuideText;
import dev.otectus.mcacrime.network.CrimeNetwork;
import dev.otectus.mcacrime.network.ServerRules;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code /crime guide [chapter] [chat [page]]} (0.8.0 review B1): the field guide without the book.
 *
 * <p>For a player it opens the guide screen at the chapter, which is the fallback for a lost book and for a save
 * that predates the item. {@code chat}, and every use from the console or a command block, prints the chapter as
 * text instead, with the server's live values. Read-only: nothing here changes the world or gives an item.
 */
public final class GuideCommand {

    private GuideCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("guide")
                .executes(ctx -> open(ctx.getSource(), null))
                .then(Commands.argument("chapter", StringArgumentType.word())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(GuideChapter.allNames(), builder))
                        .executes(ctx -> open(ctx.getSource(), StringArgumentType.getString(ctx, "chapter")))
                        .then(Commands.literal("chat")
                                .executes(ctx -> chat(ctx.getSource(), StringArgumentType.getString(ctx, "chapter"), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> chat(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "chapter"),
                                                IntegerArgumentType.getInteger(ctx, "page"))))));
    }

    static int open(CommandSourceStack source, String name) {
        GuideChapter chapter = name == null ? null : GuideChapter.byName(name).orElse(null);
        if (name != null && chapter == null) {
            return unknown(source, name);
        }
        if (source.getEntity() instanceof ServerPlayer player) {
            CrimeNetwork.openGuide(player, chapter == null ? "" : chapter.id());
            return 1;
        }
        if (chapter == null) {
            GuideText.contents().forEach(line -> source.sendSuccess(() -> line, false));
            return GuideChapter.values().length;
        }
        return chat(source, chapter.id(), 1);
    }

    static int chat(CommandSourceStack source, String name, int page) {
        GuideChapter chapter = GuideChapter.byName(name).orElse(null);
        if (chapter == null) {
            return unknown(source, name);
        }
        List<Component> lines = render(source, chapter);
        List<Component> shown = GuideText.page(chapter, lines, page);
        shown.forEach(line -> source.sendSuccess(() -> line, false));
        return shown.size();
    }

    /** One chapter as text for this source, with the server's own rule values and loaded recipes. */
    public static List<Component> render(CommandSourceStack source, GuideChapter chapter) {
        MinecraftServer server = source.getServer();
        Map<String, String> rules = ServerRules.build(server);
        List<Component> live = new ArrayList<>();
        for (CrimeHelpTopic topic : chapter.helpTopics()) {
            live.addAll(CrimeHelpPages.visibleLines(topic, source));
        }
        return GuideText.lines(chapter, rules::get, source::hasPermission, id -> recipe(server, id), live);
    }

    /** What a recipe id makes, from the recipes this server actually loaded. */
    static Component recipe(MinecraftServer server, String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        net.minecraft.world.item.crafting.Recipe<?> recipe = key == null || server == null ? null
                : server.getRecipeManager().byKey(key).map(net.minecraft.world.item.crafting.RecipeHolder::value).orElse(null);
        if (recipe == null) {
            return Component.translatable("mcacrime.guide.recipe.missing", id);
        }
        var result = recipe.getResultItem(server.registryAccess());
        if (result.isEmpty()) {
            return Component.translatable("mcacrime.guide.recipe.special");
        }
        StringBuilder inputs = new StringBuilder();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (var ingredient : recipe.getIngredients()) {
            var items = ingredient.getItems();
            if (items.length > 0) {
                seen.add(items[0].getHoverName().getString());
            }
        }
        inputs.append(String.join(", ", seen));
        return Component.translatable("mcacrime.guide.recipe.text", result.getHoverName(), inputs.toString());
    }

    private static int unknown(CommandSourceStack source, String name) {
        source.sendFailure(Component.translatable("mcacrime.guide.unknown", name));
        GuideText.contents().forEach(line -> source.sendSuccess(() -> line, false));
        return 0;
    }
}
