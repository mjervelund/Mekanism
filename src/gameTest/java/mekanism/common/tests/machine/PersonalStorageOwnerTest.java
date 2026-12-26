package mekanism.common.tests.machine;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.lib.inventory.personalstorage.AbstractPersonalStorageItemInventory;
import mekanism.common.lib.inventory.personalstorage.PersonalStorageManager;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.TileEntityPersonalStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.EmptyTemplate;
import net.neoforged.testframework.gametest.GameTest;

@ForEachTest(groups = "machine.personal_storage")
public class PersonalStorageOwnerTest {

    private static final BlockPos POS = new BlockPos(1, 1, 1);
    private static final UUID OWNER = UUID.fromString("5b0d1c1e-7c57-4f0e-9d53-3f1f5f0a6c11");
    private static final int FIRST = 64;
    private static final int LAST = 5;

    @GameTest
    @EmptyTemplate("3x3x3")
    @TestHolder(description = "Tests that breaking a filled personal storage that has no owner drops the contents exactly once.")
    public static void ownerlessDropsContentsOnce(final MekGameTestHelper helper) {
        for (BlockState state : states()) {
            for (Breaker breaker : Breaker.values()) {
                String name = state.getBlock() + " " + breaker;
                List<ItemStack> drops = place(helper, state, null, breaker);
                ItemStack storage = theStorage(helper, drops, state, name);
                helper.assertTrue(diamonds(drops) == FIRST + LAST, name + ": expected the contents once, found " + diamonds(drops));
                helper.assertFalse(storage.has(MekanismDataComponents.PERSONAL_STORAGE_ID), name + ": the dropped item has a stored inventory as well");
            }
        }
        helper.succeed();
    }

    @GameTest
    @EmptyTemplate("3x3x3")
    @TestHolder(description = "Tests that breaking a filled personal storage that has an owner keeps the contents in the dropped item.")
    public static void ownedKeepsContentsInItem(final MekGameTestHelper helper) {
        for (BlockState state : states()) {
            for (Breaker breaker : Breaker.values()) {
                String name = state.getBlock() + " " + breaker;
                List<ItemStack> drops = place(helper, state, OWNER, breaker);
                ItemStack storage = theStorage(helper, drops, state, name);
                helper.assertTrue(diamonds(drops) == 0, name + ": the contents were dropped next to the item");
                helper.assertTrue(OWNER.equals(storage.get(MekanismDataComponents.OWNER)), name + ": the dropped item lost its owner");
                AbstractPersonalStorageItemInventory inventory = PersonalStorageManager.getInventoryForUnchecked(storage.get(MekanismDataComponents.PERSONAL_STORAGE_ID), OWNER);
                helper.assertTrue(inventory != null, name + ": the dropped item has no stored inventory");
                long stored = 0;
                for (IInventorySlot slot : inventory.getContainers()) {
                    stored += slot.amountAsLong();
                }
                helper.assertTrue(stored == FIRST + LAST, name + ": expected the contents in the item, found " + stored);
            }
        }
        helper.succeed();
    }

    private static List<BlockState> states() {
        return List.of(MekanismBlocks.PERSONAL_BARREL.defaultState(), MekanismBlocks.PERSONAL_CHEST.defaultState());
    }

    /// Places a filled storage, breaks it and returns (and removes) all items that came out of it
    private static List<ItemStack> place(MekGameTestHelper helper, BlockState state, UUID owner, Breaker breaker) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(POS);
        level.setBlockAndUpdate(pos, state);
        TileEntityPersonalStorage tile = helper.getBlockEntity(POS, TileEntityPersonalStorage.class);
        if (owner != null) {
            tile.setOwnerUUID(owner, null);
        }
        List<IInventorySlot> slots = tile.getInventorySlots();
        slots.getFirst().setContents(ItemResource.of(Items.DIAMOND), FIRST, null);
        slots.getLast().setContents(ItemResource.of(Items.DIAMOND), LAST, null);
        List<ItemStack> drops = new ArrayList<>(breaker.breakBlock(level, pos));
        helper.assertTrue(level.getBlockState(pos).isAir(), state.getBlock() + " " + breaker + ": the block is still there");
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2))) {
            drops.add(item.getItem().copy());
            item.discard();
        }
        return drops;
    }

    private static ItemStack theStorage(MekGameTestHelper helper, List<ItemStack> drops, BlockState state, String name) {
        List<ItemStack> storages = drops.stream().filter(stack -> stack.is(state.getBlock().asItem())).toList();
        helper.assertTrue(storages.size() == 1 && storages.getFirst().count() == 1, name + ": expected one dropped storage, found " + storages);
        return storages.getFirst();
    }

    private static int diamonds(List<ItemStack> drops) {
        return drops.stream().filter(stack -> stack.is(Items.DIAMOND)).mapToInt(ItemStack::count).sum();
    }

    private enum Breaker {
        /// What most machines do: ask for the drops, then remove the block
        MACHINE {
            @Override
            List<ItemStack> breakBlock(ServerLevel level, BlockPos pos) {
                List<ItemStack> drops = Block.getDrops(level.getBlockState(pos), level, pos, level.getBlockEntity(pos));
                level.removeBlock(pos, false);
                return drops;
            }
        },
        DESTROY {
            @Override
            List<ItemStack> breakBlock(ServerLevel level, BlockPos pos) {
                level.destroyBlock(pos, true);
                return List.of();
            }
        },
        /// A machine that asks for the drops, finds no room for them, and asks again later
        TWICE {
            @Override
            List<ItemStack> breakBlock(ServerLevel level, BlockPos pos) {
                Block.getDrops(level.getBlockState(pos), level, pos, level.getBlockEntity(pos));
                return MACHINE.breakBlock(level, pos);
            }
        };

        abstract List<ItemStack> breakBlock(ServerLevel level, BlockPos pos);
    }
}
