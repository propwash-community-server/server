package community.propwash.sudo;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * /sudo <player> <command>: runs the command as that player, as if they had typed it (their
 * permissions, position and world; they see its output). Players with the exempt permission can only
 * be targeted by themselves.
 */
public final class Sudo implements ModInitializer {
    static final String PERMISSION = "propwash.sudo";
    static final String EXEMPT = "propwash.sudo.exempt";

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("sudo").requires(source -> permitted(source, PERMISSION))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("command", StringArgumentType.greedyString())
                                        .suggests((c, builder) -> suggest(dispatcher, c, builder))
                                        .executes(Sudo::run)))));
    }

    private static int run(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        CommandSourceStack source = c.getSource();
        ServerPlayer target = EntityArgument.getPlayer(c, "player");
        String command = StringArgumentType.getString(c, "command");
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.isBlank()) {
            source.sendFailure(Component.literal("Give a command to run."));
            return 0;
        }
        if (source.getPlayer() != target && permitted(target.createCommandSourceStack(), EXEMPT)) {
            source.sendFailure(Component.literal(target.getGameProfile().name() + " can't be sudo'd."));
            return 0;
        }
        String shown = "/" + command;
        // Logged, and shown to other ops, so it's clear who really ran it.
        source.sendSuccess(() -> Component.literal("Running " + shown + " as " + target.getGameProfile().name()), true);
        source.getServer().getCommands().performPrefixedCommand(target.createCommandSourceStack(), command);
        return 1;
    }

    /** Tab completion as the target would get it. */
    private static CompletableFuture<Suggestions> suggest(CommandDispatcher<CommandSourceStack> dispatcher,
            CommandContext<CommandSourceStack> c, SuggestionsBuilder builder) {
        ServerPlayer target;
        try {
            target = EntityArgument.getPlayer(c, "player");
        } catch (CommandSyntaxException e) {
            return builder.buildFuture();
        }
        String remaining = builder.getRemaining();
        int skip = remaining.startsWith("/") ? 1 : 0;
        int offset = builder.getStart() + skip;
        ParseResults<CommandSourceStack> parse = dispatcher.parse(remaining.substring(skip), target.createCommandSourceStack());
        return dispatcher.getCompletionSuggestions(parse).thenApply(suggestions -> {
            List<Suggestion> shifted = suggestions.getList().stream()
                    .map(s -> new Suggestion(StringRange.between(s.getRange().getStart() + offset, s.getRange().getEnd() + offset),
                            s.getText(), s.getTooltip()))
                    .toList();
            return Suggestions.create(builder.getInput(), shifted);
        });
    }

    private static java.lang.invoke.MethodHandle permissionCheck;

    static {
        try {
            permissionCheck = java.lang.invoke.MethodHandles.publicLookup().findStatic(
                    Class.forName("me.lucko.fabric.api.permissions.v0.Permissions"), "check",
                    java.lang.invoke.MethodType.methodType(boolean.class,
                            net.minecraft.commands.SharedSuggestionProvider.class, String.class, boolean.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            permissionCheck = null; // no permissions mod: only ops (level 2)
        }
    }

    static boolean permitted(CommandSourceStack source, String permission) {
        if (permissionCheck == null) {
            return source.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
        }
        try {
            return (boolean) permissionCheck.invokeExact((net.minecraft.commands.SharedSuggestionProvider) source, permission, false);
        } catch (Throwable e) {
            return false;
        }
    }
}
