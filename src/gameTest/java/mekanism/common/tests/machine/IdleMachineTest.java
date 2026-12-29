package mekanism.common.tests.machine;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import mekanism.api.chemical.ChemicalIds;
import mekanism.api.chemical.ChemicalResource;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.fluid.IFluidTank;
import mekanism.api.inventory.IInventorySlot;
import mekanism.api.upgrade.UpgradeIds;
import mekanism.common.content.blocktype.FactoryType;
import mekanism.common.inventory.slot.InputInventorySlot;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tier.FactoryTier;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.interfaces.IRedstoneControl.RedstoneControl;
import mekanism.common.tile.machine.TileEntityChemicalDissolutionChamber;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

/// Machines leave out their recipe checks while they are idle and nothing changes. That must not be visible: two machines get the same random changes at the same time, one of
/// them is marked as changed every tick, so that it never leaves out anything. Everything they save has to be the same after every tick.
@ForEachTest(groups = "machine.idle")
public class IdleMachineTest {

    private static final int TICKS = 1_500;
    private static final BlockPos AWAKE = new BlockPos(0, 1, 0), NORMAL = new BlockPos(4, 1, 0);

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "A smelting factory that leaves out idle checks does the same in every tick as one that does not.")
    public static void smeltingFactory(final DynamicTest test) {
        compare(test, () -> MekanismBlocks.getFactory(FactoryTier.ULTIMATE, FactoryType.SMELTING).defaultState(), IdleMachineTest::itemWork, IdleMachineTest::itemEvent);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "A smelting factory with automatic sorting that leaves out idle checks does the same in every tick as one that does not.")
    public static void sortingFactory(final DynamicTest test) {
        compare(test, () -> MekanismBlocks.getFactory(FactoryTier.ULTIMATE, FactoryType.SMELTING).defaultState(), IdleMachineTest::itemWork, (tile, random) -> {
            if (!((TileEntityFactory<?>) tile).isSorting()) {
                ((TileEntityFactory<?>) tile).toggleSorting();
            }
            itemEvent(tile, random);
        });
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "An energized smelter that leaves out idle checks does the same in every tick as one that does not.")
    public static void energizedSmelter(final DynamicTest test) {
        compare(test, () -> MekanismBlocks.ENERGIZED_SMELTER.defaultState(), IdleMachineTest::itemWork, IdleMachineTest::itemEvent);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "An electrolytic separator that leaves out idle checks does the same in every tick as one that does not.")
    public static void electrolyticSeparator(final DynamicTest test) {
        compare(test, () -> MekanismBlocks.ELECTROLYTIC_SEPARATOR.defaultState(), tile -> {
            tile.getFluidTanks().getFirst().setContents(FluidResource.of(Fluids.WATER), 400, null);
            tile.getChemicalTanks().forEach(tank -> tank.setContents(tank.stackHelper().empty(), null));
        }, (tile, random) -> {
            IFluidTank water = tile.getFluidTanks().getFirst();
            switch (random.nextInt(3)) {
                case 0 -> water.setContents(FluidResource.of(Fluids.WATER), 1 + random.nextInt(400), null);
                case 1 -> water.setContents(water.stackHelper().empty(), null);
                default -> {
                    IChemicalTank tank = tile.getChemicalTanks().get(random.nextInt(2));
                    if (random.nextBoolean() || tank.isEmpty()) {
                        tank.setContents(tank.stackHelper().empty(), null);
                    } else {
                        //Full output, the machine has to stop until there is space again
                        tank.setContents(tank.resource(), tank.capacityAsLong(tank.resource()), null);
                    }
                }
            }
        });
    }

    /// The use of gas is random, so two chambers never do the same. This one stands idle for long enough to leave out checks each time before it gets what it was missing.
    @GameTest(timeoutTicks = 2_000)
    @TestHolder(description = "An idle dissolution chamber starts again when its missing input arrives, also when the gas only suffices for a lucky draw.")
    public static void dissolutionChamberStartsAgain(final DynamicTest test) {
        test.registerGameTestTemplate(() -> StructureTemplateBuilder.withSize(1, 1, 1).set(0, 0, 0, MekanismBlocks.CHEMICAL_DISSOLUTION_CHAMBER.defaultState()));
        test.onGameTest(MekGameTestHelper.class, helper -> {
            //The buffer only lasts for a few ticks of work. Setting it to what it already is does not count as a change
            helper.onEachTick(() -> fillEnergy(helper.getBlockEntity(0, 0, 0, TileEntityChemicalDissolutionChamber.class)));
            helper.startSequence()
              .thenMap(() -> helper.getBlockEntity(0, 0, 0, TileEntityChemicalDissolutionChamber.class))
              .thenIdle(20)
              .thenExecute(tile -> input(tile).setContents(ItemResource.of(Items.RAW_IRON), 30, null))
              .thenIdle(150)
              .thenExecute(tile -> {
                  helper.assertTrue(tile.outputTank.isEmpty(), "Dissolved without gas");
                  tile.injectTank.setContents(ChemicalResource.of(helper.getLevel().registryAccess().getOrThrow(ChemicalIds.SULFURIC_ACID)), 1_000, null);
              })
              .thenWaitUntil(tile -> helper.assertFalse(tile.outputTank.isEmpty(), "Did not start again after gas arrived"))
              .thenExecute(tile -> tile.outputTank.setContents(tile.outputTank.resource(), TileEntityChemicalDissolutionChamber.MAX_CHEMICAL, null))
              .thenIdle(150)
              .thenExecute(tile -> {
                  helper.assertFalse(tile.getActive(), "Works with a full output");
                  tile.outputTank.setContents(tile.outputTank.stackHelper().empty(), null);
              })
              .thenWaitUntil(tile -> helper.assertFalse(tile.outputTank.isEmpty(), "Did not start again after the output was emptied"))
              .thenExecute(tile -> {
                  //One unit of gas at a time. It has to use up each of them, whatever the draw says it needs
                  tile.outputTank.setContents(tile.outputTank.stackHelper().empty(), null);
              })
              .thenWaitUntil(tile -> {
                  if (tile.injectTank.isEmpty() || tile.injectTank.amountAsLong() > 1) {
                      tile.injectTank.setContents(ChemicalResource.of(helper.getLevel().registryAccess().getOrThrow(ChemicalIds.SULFURIC_ACID)), 1, null);
                  }
                  helper.assertFalse(tile.outputTank.isEmpty(), "Did not finish with little gas");
              })
              .thenSucceed();
        });
    }

    private static void compare(DynamicTest test, Supplier<BlockState> machine, Consumer<TileEntityMekanism> work, BiConsumer<TileEntityMekanism, RandomSource> event) {
        test.registerGameTestTemplate(() -> StructureTemplateBuilder.withSize(5, 2, 1)
              .set(0, 0, 0, Blocks.STONE.defaultBlockState())
              .set(4, 0, 0, Blocks.STONE.defaultBlockState())
              .set(0, 1, 0, machine.get())
              .set(4, 1, 0, machine.get())
        );
        test.onGameTest(MekGameTestHelper.class, helper -> {
            long seed = helper.getLevel().getRandom().nextLong();
            RandomSource random = RandomSource.create(seed);
            RegistryAccess registries = helper.getLevel().registryAccess();
            int[] state = new int[3];//next event, ticks at work, events
            //The buffer of a machine only lasts for a few ticks. With power it is filled every tick, which is no change while it is full
            boolean[] powered = {true};
            helper.onEachTick(() -> {
                TileEntityMekanism awake = helper.getBlockEntity(AWAKE, TileEntityMekanism.class);
                TileEntityMekanism normal = helper.getBlockEntity(NORMAL, TileEntityMekanism.class);
                CompoundTag expected = awake.saveWithoutMetadata(registries), actual = normal.saveWithoutMetadata(registries);
                if (!expected.equals(actual) || awake.getActive() != normal.getActive()) {
                    helper.fail("Different after event " + state[2] + ", seed " + seed + ": expected active " + awake.getActive() + " " + expected + " but got " + normal.getActive() + " " + actual);
                }
                if (awake.getActive()) {
                    state[1]++;
                }
                if (--state[0] <= 0) {
                    //Mostly short waits, sometimes long enough for the regular check after some time
                    state[0] = 1 + random.nextInt(random.nextInt(5) == 0 ? 250 : 25);
                    boolean startWork = state[2] == 0 || random.nextInt(6) == 0;
                    if (state[2]++ == 0) {
                        state[0] = 100;
                    }
                    long eventSeed = random.nextLong();
                    for (BlockPos pos : List.of(AWAKE, NORMAL)) {
                        TileEntityMekanism tile = helper.getBlockEntity(pos, TileEntityMekanism.class);
                        if (startWork) {
                            //Random changes alone often leave a machine that can't do anything for the rest of the test
                            tile.setControlType(RedstoneControl.DISABLED);
                            powered[0] = true;
                            work.accept(tile);
                            continue;
                        }
                        RandomSource eventRandom = RandomSource.create(eventSeed);
                        switch (eventRandom.nextInt(10)) {
                            case 0 -> {
                                powered[0] = false;
                                tile.getEnergyContainer().setEnergy(eventRandom.nextBoolean() ? 0 : eventRandom.nextInt(2_000), null);
                            }
                            case 1 -> tile.setControlType(eventRandom.nextBoolean() ? RedstoneControl.DISABLED : RedstoneControl.HIGH);
                            case 2 -> helper.setBlock(pos.below(), eventRandom.nextBoolean() ? Blocks.REDSTONE_BLOCK : Blocks.STONE);
                            case 3 -> tile.getComponent().addUpgrades(registries, registries.getOrThrow(eventRandom.nextBoolean() ? UpgradeIds.SPEED : UpgradeIds.ENERGY), 1);
                            case 4, 5 -> powered[0] = true;
                            default -> event.accept(tile, eventRandom);
                        }
                    }
                }
                if (powered[0]) {
                    fillEnergy(awake);
                    fillEnergy(normal);
                }
                awake.markForSave();
            });
            helper.runAfterDelay(TICKS, () -> {
                helper.assertTrue(state[1] > TICKS / 20, "Machines hardly worked, the test shows nothing: " + state[1] + " ticks, seed " + seed);
                helper.succeed();
            });
        });
    }

    private static void fillEnergy(TileEntityMekanism tile) {
        tile.getEnergyContainer().setEnergy(tile.getEnergyContainer().getCapacityAsLong(), null);
    }

    private static IInventorySlot input(TileEntityChemicalDissolutionChamber tile) {
        return tile.getInventorySlots().stream().filter(slot -> slot instanceof InputInventorySlot).findFirst().orElseThrow();
    }

    /// Everything the machine needs, and space for what it makes
    private static void itemWork(TileEntityMekanism tile) {
        for (IInventorySlot slot : tile.getInventorySlots()) {
            if (slot instanceof InputInventorySlot) {
                slot.setContents(ItemResource.of(Items.RAW_IRON), 16, null);
            } else {
                slot.setContents(slot.stackHelper().empty(), null);
            }
        }
    }

    /// Puts something in or takes something out of any slot, also what does not belong together
    private static void itemEvent(TileEntityMekanism tile, RandomSource random) {
        List<IInventorySlot> slots = tile.getInventorySlots();
        IInventorySlot slot = slots.get(random.nextInt(slots.size()));
        if (random.nextInt(4) == 0) {
            slot.setContents(slot.stackHelper().empty(), null);
        } else {
            Item item = switch (random.nextInt(4)) {
                case 0 -> Items.IRON_INGOT;
                case 1 -> Items.RAW_GOLD;
                default -> Items.RAW_IRON;
            };
            slot.setContents(ItemResource.of(item), 1 + random.nextInt(64), null);
        }
    }
}
