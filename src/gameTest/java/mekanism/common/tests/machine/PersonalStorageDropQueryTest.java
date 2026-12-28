package mekanism.common.tests.machine;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.Mekanism;
import mekanism.common.content.miner.MinerItemStackFilter;
import mekanism.common.lib.inventory.personalstorage.AbstractPersonalStorageItemInventory;
import mekanism.common.lib.inventory.personalstorage.PersonalStorageManager;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.TileEntityPersonalStorage;
import mekanism.common.tile.machine.TileEntityDigitalMiner;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

@ForEachTest(groups = "machine.personal_storage")
public class PersonalStorageDropQueryTest {

    private static final BlockPos POS = new BlockPos(2, 2, 2);
    private static final int SLOTS = 54;

    @GameTest
    @EmptyTemplate("5x5x5")
    @TestHolder(description = "Tests that asking what a filled personal storage would drop doesn't store its contents.")
    public static void askingStoresNothing(final MekGameTestHelper helper) {
        int asked = 100;
        for (BlockState state : states()) {
            UUID owner = UUID.randomUUID();
            place(helper, POS, state, owner);
            for (int i = 0; i < asked; i++) {
                ask(helper.getLevel(), helper.absolutePos(POS));
            }
            Saved saved = saved(helper, owner);
            helper.assertTrue(saved.inventories() == 0, state.getBlock() + ": asked " + asked + " times, " + saved);
            helper.getLevel().destroyBlock(helper.absolutePos(POS), false);
        }
        helper.succeed();
    }

    @GameTest
    @EmptyTemplate("5x5x5")
    @TestHolder(description = "Tests that every way to break a filled personal storage stores its contents exactly once.")
    public static void breakingStoresContentsOnce(final MekGameTestHelper helper) {
        for (BlockState state : states()) {
            for (Breaker breaker : Breaker.values()) {
                String name = state.getBlock() + " " + breaker;
                UUID owner = UUID.randomUUID();
                BlockPos pos = helper.absolutePos(POS);
                place(helper, POS, state, owner);
                ask(helper.getLevel(), pos);
                List<ItemStack> drops = new ArrayList<>(breaker.how.breakBlock(helper, pos));
                helper.assertFalse(helper.getLevel().getBlockState(pos).is(state.getBlock()), name + ": the block is still there");
                collect(helper.getLevel(), pos, drops);
                checkOnce(helper, drops, state, owner, name);
            }
        }
        helper.succeed();
    }

    @GameTest
    @EmptyTemplate("5x5x5")
    @TestHolder(description = "Tests that a refused break leaves a filled personal storage alone.")
    public static void refusedBreakStoresNothing(final MekGameTestHelper helper) {
        for (BlockState state : states()) {
            UUID owner = UUID.randomUUID();
            BlockPos pos = helper.absolutePos(POS);
            place(helper, POS, state, owner);
            Consumer<BreakBlockEvent> refuse = event -> {
                if (event.getPos().equals(pos)) {
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, BreakBlockEvent.class, refuse);
            try {
                ask(helper.getLevel(), pos);
                player(helper).gameMode.destroyBlock(pos);
            } finally {
                NeoForge.EVENT_BUS.unregister(refuse);
            }
            helper.assertTrue(count(helper.getBlockEntity(POS, TileEntityPersonalStorage.class).getInventorySlots()) == SLOTS, state.getBlock() + ": lost contents");
            Saved saved = saved(helper, owner);
            helper.assertTrue(saved.inventories() == 0, state.getBlock() + ": refused, but " + saved);
            helper.getLevel().destroyBlock(pos, false);
        }
        helper.succeed();
    }

    @GameTest
    @EmptyTemplate("5x5x5")
    @TestHolder(description = "Tests that a personal storage that was broken and put back drops its contents, and that the items of both breaks don't share them.")
    public static void rolledBackBreak(final MekGameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(POS);
        for (BlockState state : states()) {
            for (boolean sameTile : new boolean[]{true, false}) {
                String name = state.getBlock() + (sameTile ? " same tile" : " from its snapshot");
                UUID owner = UUID.randomUUID();
                place(helper, POS, state, owner);
                BlockEntity tile = level.getBlockEntity(pos);
                CompoundTag snapshot = tile.saveWithFullMetadata(level.registryAccess());
                ItemStack first = ask(level, pos).getFirst();
                level.removeBlock(pos, false);
                level.setBlockAndUpdate(pos, state);
                level.setBlockEntity(sameTile ? tile : BlockEntity.loadStatic(pos, state, snapshot, level.registryAccess()));
                List<ItemStack> drops = new ArrayList<>(ask(level, pos));
                level.removeBlock(pos, false);
                collect(level, pos, drops);
                ItemStack second = storage(helper, drops, state, name);
                helper.assertFalse(id(first).equals(id(second)), name + ": both items open the same contents");
                helper.assertTrue(count(inventory(second, owner)) == SLOTS, name + ": the contents are not in the item");
                helper.assertTrue(saved(helper, owner).inventories() == 2, name + ": " + saved(helper, owner));
            }
        }
        helper.succeed();
    }

    @GameTest
    @EmptyTemplate("5x5x5")
    @TestHolder(description = "Tests that contents that change after somebody asked for the drops are not lost or doubled, and that placing the item takes them out of the save.")
    public static void contentsOfTheMomentItBreaks(final MekGameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(POS);
        for (BlockState state : states()) {
            String name = state.getBlock().toString();
            UUID owner = UUID.randomUUID();
            TileEntityPersonalStorage tile = place(helper, POS, state, owner);
            ask(level, pos);
            tile.getInventorySlots().getFirst().setContents(ItemResource.of(Items.DIAMOND), 11, null);
            ItemStack stack = ask(level, pos).getFirst();
            level.removeBlock(pos, false);
            helper.assertTrue(count(inventory(stack, owner)) == SLOTS + 10, name + ": found " + count(inventory(stack, owner)));
            level.setBlockAndUpdate(pos, state);
            tile = helper.getBlockEntity(POS, TileEntityPersonalStorage.class);
            tile.applyComponentsFromItemStack(stack);
            state.getBlock().setPlacedBy(level, pos, state, null, stack);
            helper.assertTrue(count(tile.getInventorySlots()) == SLOTS + 10, name + ": the placed block holds " + count(tile.getInventorySlots()));
            helper.assertTrue(saved(helper, owner).inventories() == 0, name + ": placed, but " + saved(helper, owner));
            level.destroyBlock(pos, false);
        }
        helper.succeed();
    }

    @GameTest(timeoutTicks = 60 * SharedConstants.TICKS_PER_SECOND)
    @EmptyTemplate("9x5x9")
    @TestHolder(description = "Tests that a digital miner without room for a filled personal storage doesn't store its contents each time it tries, and mines it once it has room.")
    public static void fullMinerStoresNothing(final MekGameTestHelper helper) {
        BlockState state = MekanismBlocks.PERSONAL_BARREL.defaultState();
        BlockPos barrel = new BlockPos(1, 1, 1);
        BlockPos minerPos = new BlockPos(4, 1, 5);
        BlockPos pos = helper.absolutePos(barrel);
        UUID owner = UUID.randomUUID();
        place(helper, barrel, state, owner);

        helper.setBlock(minerPos, MekanismBlocks.DIGITAL_MINER.value());
        TileEntityDigitalMiner miner = helper.getBlockEntity(minerPos, TileEntityDigitalMiner.class);
        MekanismBlocks.DIGITAL_MINER.value().setPlacedBy(helper.getLevel(), helper.absolutePos(minerPos), miner.getBlockState(), null, ItemStack.EMPTY);
        miner.setRadiusFromPacket(4);
        miner.setMinYFromPacket(pos.getY());
        miner.setMaxYFromPacket(pos.getY());
        MinerItemStackFilter filter = new MinerItemStackFilter();
        filter.setItemType(ItemResource.of(MekanismBlocks.PERSONAL_BARREL.asItem()));
        miner.getFilterManager().addFilter(filter);
        List<IInventorySlot> main = miner.getInventorySlots().subList(0, 27);
        main.forEach(slot -> slot.setContents(ItemResource.of(Items.DIRT), 64, null));

        AtomicInteger asked = new AtomicInteger();
        Consumer<BlockDropsEvent> counter = event -> {
            if (event.getPos().equals(pos)) {
                asked.incrementAndGet();
            }
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, true, BlockDropsEvent.class, counter);
        helper.onEachTick(() -> miner.getEnergyContainer().setEnergy(miner.getEnergyContainer().getCapacityAsLong(), null));
        long[] started = new long[1];
        helper.startSequence()
              .thenExecuteAfter(2, () -> {
                  miner.start();
                  started[0] = helper.getTick();
              })
              .thenWaitUntil(() -> helper.assertTrue(asked.get() >= 5, "asked " + asked.get() + " times"))
              .thenExecute(() -> {
                  String measured = "asked " + asked.get() + " times in " + (helper.getTick() - started[0]) + " ticks, one try every " + miner.getDelay() + " ticks, " + saved(helper, owner);
                  Mekanism.logger.info("Full digital miner: {}", measured);
                  helper.assertTrue(saved(helper, owner).inventories() == 0, measured);
                  main.getFirst().setContents(ItemResource.EMPTY, 0, null);
              })
              .thenWaitUntil(() -> helper.assertBlockPresent(Blocks.AIR, barrel))
              .thenExecute(() -> {
                  NeoForge.EVENT_BUS.unregister(counter);
                  List<ItemStack> drops = new ArrayList<>();
                  main.forEach(slot -> drops.add(slot.resource().toStack(Math.toIntExact(slot.amountAsLong()))));
                  drops.removeIf(stack -> stack.is(Items.DIRT));
                  checkOnce(helper, drops, state, owner, "digital miner");
              }).thenSucceed();
    }

    private static List<BlockState> states() {
        return List.of(MekanismBlocks.PERSONAL_BARREL.defaultState(), MekanismBlocks.PERSONAL_CHEST.defaultState());
    }

    private static TileEntityPersonalStorage place(MekGameTestHelper helper, BlockPos relative, BlockState state, UUID owner) {
        helper.getLevel().setBlockAndUpdate(helper.absolutePos(relative), state);
        TileEntityPersonalStorage tile = helper.getBlockEntity(relative, TileEntityPersonalStorage.class);
        tile.setOwnerUUID(owner, null);
        for (IInventorySlot slot : tile.getInventorySlots()) {
            slot.setContents(ItemResource.of(Items.DIAMOND), 1, null);
        }
        return tile;
    }

    private static List<ItemStack> ask(ServerLevel level, BlockPos pos) {
        return Block.getDrops(level.getBlockState(pos), level, pos, level.getBlockEntity(pos));
    }

    private static ServerPlayer player(MekGameTestHelper helper) {
        ServerPlayer player = helper.makeTickingMockServerPlayerInLevel(GameType.SURVIVAL);
        player.setPos(Vec3.atCenterOf(helper.absolutePos(POS)).add(1.5, 0, 0));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.NETHERITE_PICKAXE));
        return player;
    }

    private static void collect(ServerLevel level, BlockPos pos, List<ItemStack> drops) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3))) {
            drops.add(item.getItem().copy());
            item.discard();
        }
    }

    private static void checkOnce(MekGameTestHelper helper, List<ItemStack> drops, BlockState state, UUID owner, String name) {
        ItemStack stack = storage(helper, drops, state, name);
        helper.assertTrue(drops.stream().noneMatch(drop -> drop.is(Items.DIAMOND)), name + ": contents next to the item: " + drops);
        helper.assertTrue(owner.equals(stack.get(MekanismDataComponents.OWNER)), name + ": the item lost its owner");
        helper.assertTrue(count(inventory(stack, owner)) == SLOTS, name + ": the item holds " + count(inventory(stack, owner)));
        Saved saved = saved(helper, owner);
        helper.assertTrue(saved.inventories() == 1, name + ": broken once, " + saved);
    }

    private static ItemStack storage(MekGameTestHelper helper, List<ItemStack> drops, BlockState state, String name) {
        List<ItemStack> storages = drops.stream().filter(stack -> stack.is(state.getBlock().asItem())).toList();
        helper.assertTrue(storages.size() == 1 && storages.getFirst().count() == 1, name + ": expected one storage, found " + drops);
        return storages.getFirst();
    }

    private static UUID id(ItemStack stack) {
        return stack.get(MekanismDataComponents.PERSONAL_STORAGE_ID);
    }

    private static List<IInventorySlot> inventory(ItemStack stack, UUID owner) {
        AbstractPersonalStorageItemInventory inventory = id(stack) == null ? null : PersonalStorageManager.getInventoryForUnchecked(id(stack), owner);
        return inventory == null ? List.of() : inventory.getContainers();
    }

    private static long count(List<IInventorySlot> slots) {
        return slots.stream().mapToLong(IInventorySlot::amountAsLong).sum();
    }

    /// What the save has for this owner, read back from disk
    private static Saved saved(MekGameTestHelper helper, UUID owner) {
        helper.getLevel().getServer().getDataStorage().saveAndJoin();
        Path file = helper.getLevel().getServer().getWorldPath(LevelResource.ROOT).resolve("data/mekanism/personal_storage/" + owner + ".dat");
        if (!Files.exists(file)) {
            return new Saved(0, 0, 0);
        }
        try {
            CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            return new Saved(tag.getCompoundOrEmpty("data").size(), Files.size(file), tag.sizeInBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private record Saved(int inventories, long fileBytes, int memoryBytes) {

        @Override
        public String toString() {
            return inventories + " stored inventories, " + fileBytes + " bytes on disk, " + memoryBytes + " bytes of NBT";
        }
    }

    @FunctionalInterface
    private interface How {

        List<ItemStack> breakBlock(MekGameTestHelper helper, BlockPos pos);
    }

    private enum Breaker {
        PLAYER((helper, pos) -> {
            player(helper).gameMode.destroyBlock(pos);
            return List.of();
        }),
        /// Most machines
        ASK_THEN_REMOVE((helper, pos) -> {
            List<ItemStack> drops = ask(helper.getLevel(), pos);
            helper.getLevel().removeBlock(pos, false);
            return drops;
        }),
        /// AE2's annihilation plane
        ASK_THEN_DESTROY((helper, pos) -> {
            List<ItemStack> drops = ask(helper.getLevel(), pos);
            helper.getLevel().destroyBlock(pos, false);
            return drops;
        }),
        /// Asks for the drops of a block that is gone, and does so twice
        REMOVE_THEN_ASK((helper, pos) -> {
            ServerLevel level = helper.getLevel();
            BlockState state = level.getBlockState(pos);
            BlockEntity tile = level.getBlockEntity(pos);
            level.removeBlock(pos, false);
            Block.getDrops(state, level, pos, tile);
            return Block.getDrops(state, level, pos, tile);
        }),
        /// Takes the block entity out first, so that the block spills nothing
        TILE_FIRST((helper, pos) -> {
            List<ItemStack> drops = ask(helper.getLevel(), pos);
            helper.getLevel().removeBlockEntity(pos);
            helper.getLevel().removeBlock(pos, false);
            return drops;
        }),
        NO_SIDE_EFFECTS((helper, pos) -> {
            List<ItemStack> drops = ask(helper.getLevel(), pos);
            helper.getLevel().setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
            return drops;
        }),
        OTHER_BLOCK((helper, pos) -> {
            List<ItemStack> drops = ask(helper.getLevel(), pos);
            helper.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            return drops;
        }),
        EXPLOSION((helper, pos) -> {
            helper.getLevel().explode(null, pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5, 6, Level.ExplosionInteraction.TNT);
            return List.of();
        });

        private final How how;

        Breaker(How how) {
            this.how = how;
        }
    }
}
