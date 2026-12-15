package net.caramel.sphinx.modules.density.command;

import java.util.function.UnaryOperator;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.caramel.sphinx.core.Permissions;
import net.caramel.sphinx.modules.density.config.OreDensityConfig;
import net.caramel.sphinx.modules.density.config.OreDensityConfigFile;
import net.caramel.sphinx.modules.density.worldgen.OreFamily;
import net.caramel.sphinx.modules.density.worldgen.WorldgenState;

import java.io.IOException;
import java.util.Comparator;
import java.util.concurrent.CompletableFuture;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public final class AydCommands {
    /**
     * Offers every member of every discovered ore family. Selecting any member
     * changes the whole family, matching the behavior of {@link #familyFor}.
     */
    private static final SuggestionProvider<CommandSourceStack> ORE_BLOCKS = SuggestionProviders.serverOnly(
            (server, context, builder) -> SuggestionContext.suggestResource(
                    WorldgenState.catalog().families().stream()
                            .flatMap(family -> family.blockIds().stream())
                            .distinct()
                            .sorted(Comparator.comparing(Identifier::toString)),
                    builder));
    private static OreDensityConfigFile configFile;

    private AydCommands() {
    }

    public static void setConfigFile(OreDensityConfigFile file) {
        configFile = file;
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("ayd")
                .requires(Permissions.DENSITY_EDIT.require())
                .then(literal("set").then(argument("block", IdentifierArgument.id())
                        .suggests(ORE_BLOCKS)
                        .then(argument("multiplier", StringArgument.word()).executes(context -> set(
                                context.getSource(),
                                IdentifierArgument.getId(context, "block"),
                                StringArgument.getString(context, "multiplier")
                        )))))
                .then(literal("reset")
                        .then(literal("all").executes(context -> resetAll(context.getSource())))
                        .then(argument("block", IdentifierArgument.id())
                                .suggests(ORE_BLOCKS)
                                .executes(context -> reset(context.getSource(), IdentifierArgument.getId(context, "block")))))
                .then(literal("list").executes(context -> list(context.getSource()))));
    }

    private static int set(CommandSourceStack source, Identifier blockId, String rawMultiplier) {
        OreFamily family = familyFor(source, blockId);
        if (family == null) return 0;

        final double multiplier;
        try {
            multiplier = Double.parseDouble(rawMultiplier);
        } catch (NumberFormatException exception) {
            source.sendFailure(Component.literal("multiplier must be a finite number from 0 to 10"));
            return 0;
        }
        if (!Double.isFinite(multiplier) || multiplier < 0.0 || multiplier > 10.0) {
            source.sendFailure(Component.literal("multiplier must be a finite number from 0 to 10"));
            return 0;
        }

        if (!save(source, saved -> saved.withFamily(family.blockIds(), multiplier))) return 0;
        source.sendSuccess(() -> Component.literal("saved " + family.blockIds() + "\nConfiguration saved. Restart the server to apply world-generation changes."), false);
        return 1;
    }

    private static int reset(CommandSourceStack source, Identifier blockId) {
        OreFamily family = familyFor(source, blockId);
        if (family == null) return 0;
        if (!save(source, saved -> saved.withoutFamily(family.blockIds()))) return 0;
        source.sendSuccess(() -> Component.literal("reset " + family.blockIds() + "\nConfiguration saved. Restart the server to apply world-generation changes."), false);
        return 1;
    }

    private static int resetAll(CommandSourceStack source) {
        if (!save(source, saved -> OreDensityConfig.empty())) return 0;
        source.sendSuccess(() -> Component.literal("reset all ore overrides\nConfiguration saved. Restart the server to apply world-generation changes."), false);
        return 1;
    }

    private static int list(CommandSourceStack source) {
        boolean found = false;
        for (OreFamily family : WorldgenState.catalog().families()) {
            double active = WorldgenState.activeMultiplier(family);
            double pending = family.blockIds().stream()
                    .map(WorldgenState.savedConfig().overrides()::get)
                    .filter(value -> value != null)
                    .findFirst()
                    .orElse(1.0);
            if (active != 1.0 || pending != 1.0) {
                found = true;
                String value = Double.compare(active, pending) == 0
                        ? Double.toString(active)
                        : Double.toString(active) + " -> " + Double.toString(pending);
                for (Identifier blockId : family.blockIds()) {
                    source.sendSuccess(() -> Component.literal(blockId.getPath() + " = " + value), false);
                }
            }
        }
        if (!found) source.sendSuccess(() -> Component.literal("no ore density overrides are configured"), false);
        return 1;
    }

    private static OreFamily familyFor(CommandSourceStack source, Identifier blockId) {
        if (!BuiltInRegistries.BLOCK.containsKey(blockId)) {
            source.sendFailure(Component.literal("unregistered block: " + blockId));
            return null;
        }
        var family = WorldgenState.catalog().familyFor(blockId);
        if (family.isEmpty()) source.sendFailure(Component.literal("block is not generated by a supported ore feature: " + blockId));
        return family.orElse(null);
    }

    /** Holds the file's lock from reading the saved settings to publishing the change, so a reload cannot interleave. */
    private static boolean save(CommandSourceStack source, UnaryOperator<OreDensityConfig> change) {
        if (configFile == null) {
            source.sendFailure(Component.literal("ore density config is not available"));
            return false;
        }
        try {
            synchronized (configFile) {
                OreDensityConfig replacement = change.apply(WorldgenState.savedConfig());
                configFile.save(replacement);
                WorldgenState.publishSavedConfig(replacement);
            }
            return true;
        } catch (IOException exception) {
            source.sendFailure(Component.literal("could not save ore density config: " + exception.getMessage()));
            return false;
        }
    }
}
