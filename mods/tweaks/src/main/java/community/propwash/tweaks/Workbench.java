package community.propwash.tweaks;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.lardtom.propwash.content.DroneWorkbenchBlock;
import de.lardtom.propwash.content.DroneWorkbenchMenu;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;

/**
 * /workbench (or /wb): opens Propwash's drone workbench wherever the player is, for everyone. Only registered
 * where Propwash is loaded. The menu is Propwash's own, tied to the player's spot (sounds play there,
 * items left in it go back to the player on close), but it doesn't close for lack of a workbench block.
 */
final class Workbench {
    private Workbench() {
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        for (String name : new String[] {"workbench", "wb"}) {
            dispatcher.register(Commands.literal(name).executes(context -> open(context.getSource())));
        }
    }

    private static int open(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ContainerLevelAccess access = ContainerLevelAccess.create(player.level(), player.blockPosition());
        player.openMenu(new SimpleMenuProvider(
                (containerId, inventory, p) -> new PortableMenu(containerId, inventory, access),
                DroneWorkbenchBlock.TITLE));
        return 1;
    }

    /** The workbench without a block: stays open until the player closes it. */
    private static final class PortableMenu extends DroneWorkbenchMenu {
        PortableMenu(int containerId, Inventory inventory, ContainerLevelAccess access) {
            super(containerId, inventory, access);
        }

        @Override
        public boolean stillValid(Player player) {
            return player.isAlive();
        }
    }
}
