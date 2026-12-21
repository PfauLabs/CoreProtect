package net.coreprotect.listener.player.inspector;

import java.util.List;
import java.util.UUID;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.entity.Player;

import net.coreprotect.CoreProtect;
import net.coreprotect.bukkit.BukkitAdapter;
import net.coreprotect.config.ConfigHandler;
import net.coreprotect.database.lookup.BlockLookup;
import net.coreprotect.database.lookup.ChestTransactionLookup;
import net.coreprotect.thread.Scheduler;

public class BlockInspector extends BaseInspector {

    public void performBlockLookup(Player player, BlockState blockState) {
        Location signLocation = blockState instanceof Sign && player.getGameMode() != GameMode.CREATIVE ? blockState.getLocation() : null;
        inspectHistory(player, blockState, signLocation, null);
    }

    public void performAirBlockLookup(Player player, BlockState blockState) {
        inspectHistory(player, blockState, null, null);
    }

    public void performEntityLookup(Player player, BlockState blockState, UUID entityUuid) {
        inspectHistory(player, blockState, null, entityUuid, null);
    }

    /**
     * Block history followed by the item transactions logged at transactionLocation (armor stands, item frames).
     * Both run in one inspection, as the throttle rejects a second one started while the first is running.
     */
    public void performEntityLookup(Player player, BlockState blockState, UUID entityUuid, Location transactionLocation) {
        inspectHistory(player, blockState, null, entityUuid, transactionLocation);
    }

    private void inspectHistory(Player player, BlockState blockState, Location signLocation, UUID entityUuid) {
        inspectHistory(player, blockState, signLocation, entityUuid, null);
    }

    private void inspectHistory(Player player, BlockState blockState, Location signLocation, UUID entityUuid, Location transactionLocation) {
        World world = blockState != null ? blockState.getWorld() : null;
        if (world == null && player != null) {
            world = player.getWorld();
        }
        int rows = InspectorUiSupport.inspectorRows(world);
        long inspectGeneration = ConfigHandler.inspectSessionStore().generation();
        long requestSeq = InspectorUiSupport.acquireInspectRequestSeq(player);
        startInspection(player, () -> {
            withStatement(player, (connection, statement) -> {
                String result = entityUuid == null
                        ? BlockLookup.performLookup(null, statement, blockState, player, 0, 1, rows, null, inspectGeneration)
                        : BlockLookup.performEntityLookup(null, statement, blockState, player, 1, rows, entityUuid, inspectGeneration);
                InspectorUiSupport.deliverBlockResult(player, result, inspectGeneration, requestSeq);
                // a dialog shows one result at a time, so the transactions would replace the block history there
                if (transactionLocation != null && requestSeq == 0L) {
                    List<String> transactions = ChestTransactionLookup.performLookup(null, statement, transactionLocation, player, 1, rows, true, null, inspectGeneration);
                    InspectorUiSupport.deliverListResult(player, transactions, false, inspectGeneration, requestSeq);
                }
            });
            if (signLocation != null) {
                scheduleSignRefresh(player, signLocation);
            }
        });
    }

    private void scheduleSignRefresh(Player player, Location location) {
        CoreProtect plugin = CoreProtect.getInstance();
        Scheduler.scheduleSyncDelayedTask(plugin, () -> {
            if (!location.isWorldLoaded()) {
                return;
            }

            World world = location.getWorld();
            if (!world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) {
                return;
            }

            BlockState currentState = location.getBlock().getState();
            if (currentState instanceof Sign) {
                Runnable send = () -> {
                    if (player.isOnline() && world.equals(player.getWorld())) {
                        BukkitAdapter.ADAPTER.sendSignUpdate(player, location, (Sign) currentState);
                    }
                };
                if (ConfigHandler.isFolia) {
                    Scheduler.runTask(plugin, send, player);
                }
                else {
                    send.run();
                }
            }
        }, location, 30);
    }
}
