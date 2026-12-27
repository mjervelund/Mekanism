package mekanism.common.tests.machine;

import java.util.Arrays;
import java.util.List;
import mekanism.api.inventory.IInventorySlot;
import mekanism.api.resource.LargeResourceStack;
import mekanism.common.component.containers.resource.AttachedResources;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.registries.MekanismItems;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.machine.TileEntityFormulaicAssemblicator;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

@ForEachTest(groups = "machine.formulaic_assemblicator")
public class FormulaicAssemblicatorCraftTest {

    //Slot layout of the assemblicator's inventory: formula slot, 18 input slots, 9 crafting grid slots, 6 output slots, energy slot
    private static final int FIRST_INPUT = 1;
    private static final int FIRST_GRID = FIRST_INPUT + 18;
    private static final int FIRST_OUTPUT = FIRST_GRID + 9;
    private static final int OUTPUTS = 6;

    /// Without upgrades a craft takes two seconds, a tick to do the craft, and leave some room for setup
    private static final int CRAFT_TICKS = 2 * SharedConstants.TICKS_PER_SECOND + 5;

    private static final Item[] COAL_BLOCK = filled(Items.COAL);
    private static final Item[] CAKE = {
          Items.MILK_BUCKET, Items.MILK_BUCKET, Items.MILK_BUCKET,
          Items.SUGAR, Items.EGG, Items.SUGAR,
          Items.WHEAT, Items.WHEAT, Items.WHEAT
    };

    @GameTest(timeoutTicks = 10 * SharedConstants.TICKS_PER_SECOND)
    @TestHolder(description = "Tests that auto mode with stock control crafts until the ingredients run out, and uses exactly the ingredients of each craft.")
    public static void autoModeCrafts(final DynamicTest test) {
        register(test);
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenExecute(() -> encode(tile(helper), COAL_BLOCK))
              .thenExecuteAfter(1, () -> {
                  startAuto(helper, true);
                  //Enough for three crafts and some left over
                  tile(helper).getInventorySlots().get(FIRST_INPUT).setContents(ItemResource.of(Items.COAL), 32, null);
              })
              .thenExecuteAfter(CRAFT_TICKS, () -> {
                  assertCount(helper, Items.COAL_BLOCK, FIRST_OUTPUT, OUTPUTS, 1);
                  assertCount(helper, Items.COAL, FIRST_INPUT, 18 + 9, 23);
              })
              .thenExecuteAfter(3 * CRAFT_TICKS, () -> {
                  assertCount(helper, Items.COAL_BLOCK, FIRST_OUTPUT, OUTPUTS, 3);
                  assertCount(helper, Items.COAL, FIRST_INPUT, 18 + 9, 5);
              })
              .thenSucceed()
        );
    }

    @GameTest(timeoutTicks = 10 * SharedConstants.TICKS_PER_SECOND)
    @TestHolder(description = "Tests that a craft waits without using or creating items until the result and the remaining items all fit in the output.")
    public static void fullOutputWaits(final DynamicTest test) {
        register(test);
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenExecute(() -> encode(tile(helper), CAKE))
              .thenExecuteAfter(1, () -> {
                  startAuto(helper, false);
                  setGrid(tile(helper), CAKE, 1);
                  //One free slot: the cake fits, the three empty buckets don't
                  for (int i = 1; i < OUTPUTS; i++) {
                      output(helper, i).setContents(ItemResource.of(Items.COBBLESTONE), 64, null);
                  }
              })
              .thenExecuteAfter(2 * CRAFT_TICKS, () -> {
                  assertCount(helper, Items.CAKE, 0, FIRST_OUTPUT + OUTPUTS, 0);
                  assertCount(helper, Items.BUCKET, 0, FIRST_OUTPUT + OUTPUTS, 0);
                  assertCount(helper, Items.MILK_BUCKET, FIRST_GRID, 9, 3);
                  assertCount(helper, Items.WHEAT, FIRST_GRID, 9, 3);
                  output(helper, 1).setContents(ItemResource.EMPTY, 0, null);
              })
              .thenExecuteAfter(CRAFT_TICKS, () -> {
                  assertCount(helper, Items.CAKE, FIRST_OUTPUT, OUTPUTS, 1);
                  assertCount(helper, Items.BUCKET, FIRST_OUTPUT, OUTPUTS, 3);
                  assertCount(helper, Items.COBBLESTONE, FIRST_OUTPUT, OUTPUTS, 4 * 64);
                  for (Item ingredient : CAKE) {
                      assertCount(helper, ingredient, 0, FIRST_OUTPUT + OUTPUTS, 0);
                  }
              })
              .thenSucceed()
        );
    }

    @GameTest
    @TestHolder(description = "Tests that crafting everything by hand stops as soon as one ingredient is used up or the output is full.")
    public static void craftAllByHand(final DynamicTest test) {
        register(test);
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenExecuteAfter(1, () -> {
                  TileEntityFormulaicAssemblicator tile = tile(helper);
                  setGrid(tile, COAL_BLOCK, 10);
                  tile.getInventorySlots().get(FIRST_GRID + 4).setContents(ItemResource.of(Items.COAL), 4, null);
                  tile.craftAll(helper.getLevel());
                  assertCount(helper, Items.COAL_BLOCK, FIRST_OUTPUT, OUTPUTS, 4);
                  assertCount(helper, Items.COAL, FIRST_GRID, 9, 8 * 6);
                  //There is no recipe in the grid anymore, nothing may be crafted from the previous one
                  tile.craftAll(helper.getLevel());
                  assertCount(helper, Items.COAL_BLOCK, FIRST_OUTPUT, OUTPUTS, 4);

                  //Room for two more
                  output(helper, 0).setContents(ItemResource.of(Items.COAL_BLOCK), 62, null);
                  for (int i = 1; i < OUTPUTS; i++) {
                      output(helper, i).setContents(ItemResource.of(Items.COBBLESTONE), 64, null);
                  }
                  setGrid(tile, COAL_BLOCK, 5);
                  tile.craftAll(helper.getLevel());
                  assertCount(helper, Items.COAL_BLOCK, FIRST_OUTPUT, OUTPUTS, 64);
                  assertCount(helper, Items.COAL, FIRST_GRID, 9, 9 * 3);
              })
              .thenSucceed()
        );
    }

    @GameTest(timeoutTicks = 10 * SharedConstants.TICKS_PER_SECOND)
    @TestHolder(description = "Tests that saving and loading the assemblicator in the middle of a craft continues that craft, and doesn't lose or duplicate items.")
    public static void reloadDuringCraft(final DynamicTest test) {
        register(test);
        int[] progress = new int[1];
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenExecute(() -> encode(tile(helper), COAL_BLOCK))
              .thenExecuteAfter(1, () -> {
                  startAuto(helper, true);
                  tile(helper).getInventorySlots().get(FIRST_INPUT).setContents(ItemResource.of(Items.COAL), 20, null);
              })
              .thenExecuteAfter(CRAFT_TICKS / 2, () -> {
                  TileEntityFormulaicAssemblicator tile = tile(helper);
                  progress[0] = tile.getOperatingTicks();
                  helper.assertTrue(progress[0] > 0, "The craft did not start");
                  ServerLevel level = helper.getLevel();
                  BlockPos pos = tile.getBlockPos();
                  BlockState state = tile.getBlockState();
                  CompoundTag saved = tile.saveWithFullMetadata(level.registryAccess());
                  level.removeBlockEntity(pos);
                  BlockEntity loaded = BlockEntity.loadStatic(pos, state, saved, level.registryAccess());
                  if (loaded == null) {
                      throw helper.assertionException("Unable to load the saved assemblicator");
                  }
                  level.setBlockEntity(loaded);
              })
              .thenExecuteAfter(2, () -> {
                  helper.assertTrue(tile(helper).getOperatingTicks() >= progress[0], "The progress was lost");
                  assertCount(helper, Items.COAL, FIRST_INPUT, 18 + 9, 20);
              })
              .thenExecuteAfter(3 * CRAFT_TICKS, () -> {
                  assertCount(helper, Items.COAL_BLOCK, FIRST_OUTPUT, OUTPUTS, 2);
                  assertCount(helper, Items.COAL, FIRST_INPUT, 18 + 9, 2);
              })
              .thenSucceed()
        );
    }

    @GameTest(timeoutTicks = 10 * SharedConstants.TICKS_PER_SECOND)
    @TestHolder(description = "Tests that breaking the assemblicator during its second craft drops one block that holds the first result and all unused ingredients.")
    public static void breakDuringCraft(final DynamicTest test) {
        register(test);
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenExecute(() -> encode(tile(helper), COAL_BLOCK))
              .thenExecuteAfter(1, () -> {
                  startAuto(helper, true);
                  tile(helper).getInventorySlots().get(FIRST_INPUT).setContents(ItemResource.of(Items.COAL), 20, null);
              })
              .thenExecuteAfter(CRAFT_TICKS + CRAFT_TICKS / 2, () -> {
                  TileEntityFormulaicAssemblicator tile = tile(helper);
                  helper.assertTrue(tile.getOperatingTicks() > 0, "The second craft did not start");
                  BlockPos pos = tile.getBlockPos();
                  ServerLevel level = helper.getLevel();
                  level.destroyBlock(pos, true);
                  List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
                  helper.assertValueEqual(drops.size(), 1, "dropped stacks");
                  ItemStack drop = drops.getFirst().getItem();
                  helper.assertTrue(drop.is(MekanismBlocks.FORMULAIC_ASSEMBLICATOR.asItem()), "Expected the assemblicator to drop");
                  long coal = 0;
                  long blocks = 0;
                  for (LargeResourceStack<ItemResource> stack : drop.getOrDefault(MekanismDataComponents.ATTACHED_ITEMS.get(), AttachedResources.<ItemResource>empty()).containers()) {
                      if (stack.resource().is(Items.COAL)) {
                          coal += stack.amount();
                      } else if (stack.resource().is(Items.COAL_BLOCK)) {
                          blocks += stack.amount();
                      }
                  }
                  helper.assertValueEqual(blocks, 1L, "coal blocks in the dropped assemblicator");
                  helper.assertValueEqual(coal, 11L, "coal in the dropped assemblicator");
                  drops.getFirst().discard();
              })
              .thenSucceed()
        );
    }

    private static void register(DynamicTest test) {
        test.registerGameTestTemplate(() -> StructureTemplateBuilder.withSize(1, 1, 1).set(0, 0, 0, MekanismBlocks.FORMULAIC_ASSEMBLICATOR.defaultState()));
    }

    private static TileEntityFormulaicAssemblicator tile(MekGameTestHelper helper) {
        return helper.getBlockEntity(0, 0, 0, TileEntityFormulaicAssemblicator.class);
    }

    private static IInventorySlot output(MekGameTestHelper helper, int index) {
        return tile(helper).getInventorySlots().get(FIRST_OUTPUT + index);
    }

    private static Item[] filled(Item item) {
        Item[] grid = new Item[9];
        Arrays.fill(grid, item);
        return grid;
    }

    private static void setGrid(TileEntityFormulaicAssemblicator tile, Item[] grid, int count) {
        for (int i = 0; i < grid.length; i++) {
            tile.getInventorySlots().get(FIRST_GRID + i).setContents(ItemResource.of(grid[i]), count, null);
        }
    }

    /// Puts the recipe in the grid, encodes it, and empties the grid again. The formula is loaded on the next tick
    private static void encode(TileEntityFormulaicAssemblicator tile, Item[] grid) {
        setGrid(tile, grid, 1);
        tile.getFormulaSlot().setContents(ItemResource.of(MekanismItems.CRAFTING_FORMULA.asItem()), 1, null);
        tile.encodeFormula();
        for (int i = 0; i < grid.length; i++) {
            tile.getInventorySlots().get(FIRST_GRID + i).setContents(ItemResource.EMPTY, 0, null);
        }
    }

    private static void startAuto(MekGameTestHelper helper, boolean stockControl) {
        TileEntityFormulaicAssemblicator tile = tile(helper);
        helper.assertTrue(tile.hasValidFormula(), "The formula was not loaded");
        //The machine only stores enough energy for a few ticks, so power it the whole time like a cable would
        BlockPos pos = tile.getBlockPos();
        helper.onEachTick(() -> {
            if (helper.getLevel().getBlockEntity(pos) instanceof TileEntityFormulaicAssemblicator powered) {
                powered.energyContainer().setEnergy(powered.energyContainer().getCapacityAsLong(), null);
            }
        });
        if (stockControl) {
            tile.toggleStockControl(helper.getLevel());
        }
        tile.nextMode();
        helper.assertTrue(tile.getAutoMode() && tile.getStockControl() == stockControl, "Unable to configure the assemblicator");
    }

    private static void assertCount(MekGameTestHelper helper, Item item, int firstSlot, int slots, int expected) {
        long found = 0;
        for (IInventorySlot slot : tile(helper).getInventorySlots().subList(firstSlot, firstSlot + slots)) {
            if (slot.resource().is(item)) {
                found += slot.amountAsLong();
            }
        }
        if (found != expected) {
            TileEntityFormulaicAssemblicator tile = tile(helper);
            throw helper.assertionException("Expected " + expected + " " + item + " in slots " + firstSlot + " to " + (firstSlot + slots - 1) + " but found " + found
                                            + " (progress " + tile.getOperatingTicks() + "/" + tile.getTicksRequired() + ")");
        }
    }
}
