package mekanism.common.tests.machine;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalIds;
import mekanism.api.chemical.ChemicalResource;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.fluid.IFluidTank;
import mekanism.api.inventory.IInventorySlot;
import mekanism.api.upgrade.UpgradeIds;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.blocktype.FactoryType;
import mekanism.common.inventory.slot.FactoryInputInventorySlot;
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
import net.minecraft.resources.ResourceKey;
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
import org.jspecify.annotations.Nullable;

/// Machines leave out their recipe checks while they are idle and nothing changes. That must not be visible: two machines get the same random changes at the same time, one of
/// them is marked as changed every tick, so that it never leaves out anything. Everything they save has to be the same after every tick.
@ForEachTest(groups = "machine.idle")
public class IdleMachineTest {

    private static final int TICKS = 1_500;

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

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Enriching factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void enrichingFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.ENRICHING, List.of(Items.RAW_IRON, Items.REDSTONE, Items.RAW_GOLD), null, null);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Crushing factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void crushingFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.CRUSHING, List.of(Items.COBBLESTONE, Items.IRON_INGOT, Items.GRAVEL), null, null);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Smelting factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void smeltingFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.SMELTING, List.of(Items.RAW_IRON, Items.RAW_GOLD, Items.IRON_INGOT), null, null);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Compressing factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void compressingFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.COMPRESSING, List.of(Items.GLOWSTONE_DUST, Items.IRON_INGOT), List.of(ChemicalIds.OSMIUM, ChemicalIds.OXYGEN), null);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Combining factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void combiningFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.COMBINING, List.of(Items.DYE.blue(), Items.DYE.green(), Items.DYE.gray()), null, Items.DYE.white());
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Purifying factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void purifyingFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.PURIFYING, List.of(Items.RAW_IRON, Items.RAW_GOLD, Items.IRON_INGOT), List.of(ChemicalIds.OXYGEN, ChemicalIds.OSMIUM), null);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Injecting factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void injectingFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.INJECTING, List.of(Items.BRICK, Items.RAW_IRON, Items.RAW_GOLD), List.of(ChemicalIds.WATER_VAPOR, ChemicalIds.HYDROGEN_CHLORIDE), null);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Infusing factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void infusingFactories(final DynamicTest test) {
        compareFactories(test, FactoryType.INFUSING, List.of(Items.SAND, Items.IRON_INGOT, Items.DIRT), List.of(ChemicalIds.BIO, ChemicalIds.CARBON), null);
    }

    @GameTest(timeoutTicks = TICKS + 100)
    @TestHolder(description = "Sawing factories of all tiers that leave out idle checks do the same in every tick as ones that do not.")
    public static void sawingFactories(final DynamicTest test) {
        //Only what always gives its second output, or has none. Otherwise it is a random draw
        compareFactories(test, FactoryType.SAWING, List.of(Items.BOOKSHELF, Items.CHEST, Items.ITEM_FRAME, Items.IRON_INGOT), null, null);
    }

    private static void compareFactories(DynamicTest test, FactoryType type, List<Item> inputs, @Nullable List<ResourceKey<Chemical>> chemicals, @Nullable Item extra) {
        List<Supplier<BlockState>> machines = FactoryTier.VALUES.stream().<Supplier<BlockState>>map(tier -> () -> MekanismBlocks.getFactory(tier, type).defaultState()).toList();
        //Random usage of the chemical would make two factories differ on their own
        boolean constantUsage = type == FactoryType.PURIFYING || type == FactoryType.INJECTING;
        compare(test, machines, constantUsage, tile -> {
            for (IInventorySlot slot : tile.getInventorySlots()) {
                if (slot instanceof FactoryInputInventorySlot) {
                    //Some recipes need three. Not many more than that, so that the machine runs out and has to start again
                    slot.setContents(ItemResource.of(inputs.getFirst()), 4, null);
                } else if (extra != null && slot instanceof InputInventorySlot) {
                    slot.setContents(ItemResource.of(extra), 64, null);
                } else {
                    slot.setContents(slot.stackHelper().empty(), null);
                }
            }
            if (chemicals != null) {
                setChemical(tile, chemicals.getFirst(), Integer.MAX_VALUE);
            }
        }, (tile, random) -> {
            if (random.nextInt(8) == 0) {
                ((TileEntityFactory<?>) tile).toggleSorting();
            } else if (chemicals != null && random.nextInt(3) == 0) {
                switch (random.nextInt(4)) {
                    case 0 -> {
                        IChemicalTank tank = tile.getChemicalTanks().getFirst();
                        tank.setContents(tank.stackHelper().empty(), null);
                    }
                    case 1 -> setChemical(tile, chemicals.getFirst(), 1 + random.nextInt(20));
                    case 2 -> setChemical(tile, chemicals.getLast(), 200);
                    default -> setChemical(tile, chemicals.getFirst(), 200);
                }
            } else {
                List<IInventorySlot> slots = tile.getInventorySlots();
                IInventorySlot slot = slots.get(random.nextInt(slots.size()));
                if (random.nextInt(3) == 0) {
                    slot.setContents(slot.stackHelper().empty(), null);
                } else {
                    Item item = extra != null && !(slot instanceof FactoryInputInventorySlot) ? extra : inputs.get(random.nextInt(inputs.size()));
                    slot.setContents(ItemResource.of(item), 1 + random.nextInt(4), null);
                }
            }
        });
    }

    private static void setChemical(TileEntityMekanism tile, ResourceKey<Chemical> chemical, int amount) {
        IChemicalTank tank = tile.getChemicalTanks().getFirst();
        ChemicalResource resource = ChemicalResource.of(Objects.requireNonNull(tile.getLevel()).registryAccess().getOrThrow(chemical));
        tank.setContents(resource, Math.min(amount, tank.capacityAsLong(resource)), null);
    }

    private static void compare(DynamicTest test, Supplier<BlockState> machine, Consumer<TileEntityMekanism> work, BiConsumer<TileEntityMekanism, RandomSource> event) {
        compare(test, List.of(machine), false, work, event);
    }

    private static void compare(DynamicTest test, List<Supplier<BlockState>> machines, boolean constantUsage, Consumer<TileEntityMekanism> work,
          BiConsumer<TileEntityMekanism, RandomSource> event) {
        test.registerGameTestTemplate(() -> {
            StructureTemplateBuilder builder = StructureTemplateBuilder.withSize(5, 2, 2 * machines.size() - 1);
            for (int i = 0; i < machines.size(); i++) {
                builder.set(0, 0, 2 * i, Blocks.STONE.defaultBlockState()).set(4, 0, 2 * i, Blocks.STONE.defaultBlockState());
            }
            return builder;
        });
        test.onGameTest(MekGameTestHelper.class, helper -> {
            List<Twins> all = new ArrayList<>();
            withUsage(constantUsage, () -> {
                for (int i = 0; i < machines.size(); i++) {
                    all.add(new Twins(helper, new BlockPos(0, 1, 2 * i), new BlockPos(4, 1, 2 * i), machines.get(i).get(), work, event));
                }
            });
            helper.onEachTick(() -> withUsage(constantUsage, () -> all.forEach(Twins::tick)));
            helper.runAfterDelay(TICKS, () -> {
                int ticksActive = all.stream().mapToInt(twins -> twins.ticksActive).sum();
                helper.assertTrue(ticksActive > all.size() * TICKS / 20, all + " hardly worked, the test shows nothing: " + ticksActive + " ticks");
                int starts = all.stream().mapToInt(twins -> twins.starts).sum();
                helper.assertTrue(starts > all.size(), all + " only started to work " + starts + " times, the test shows nothing");
                //Machines that go on working mark their chunk as changed, which the save tests in later batches would see
                all.forEach(twins -> twins.positions.forEach(pos -> helper.setBlock(pos, Blocks.AIR)));
                all.clear();
                helper.succeed();
            });
        });
    }

    /// Machines look at this setting when they are created and when their upgrades change
    private static void withUsage(boolean constant, Runnable action) {
        boolean randomized = MekanismConfig.usage.randomizedConsumption.get();
        if (constant) {
            MekanismConfig.usage.randomizedConsumption.set(false);
        }
        try {
            action.run();
        } finally {
            if (constant) {
                MekanismConfig.usage.randomizedConsumption.set(randomized);
            }
        }
    }

    /// Two machines that get the same changes. The first one is kept awake
    private static class Twins {

        private final MekGameTestHelper helper;
        private final List<BlockPos> positions;
        private final BlockState machine;
        private final Consumer<TileEntityMekanism> work;
        private final BiConsumer<TileEntityMekanism, RandomSource> event;
        private final long seed;
        private final RandomSource random;
        //The buffer of a machine only lasts for a few ticks. With power it is filled every tick, which is no change while it is full
        private boolean powered = true;
        private boolean wasActive;
        private int untilEvent, events, ticksActive, starts;

        private Twins(MekGameTestHelper helper, BlockPos awake, BlockPos normal, BlockState machine, Consumer<TileEntityMekanism> work,
              BiConsumer<TileEntityMekanism, RandomSource> event) {
            this.helper = helper;
            this.positions = List.of(awake, normal);
            this.machine = machine;
            this.work = work;
            this.event = event;
            seed = helper.getLevel().getRandom().nextLong();
            random = RandomSource.create(seed);
            for (BlockPos pos : positions) {
                helper.setBlock(pos, machine);
            }
        }

        private void tick() {
            RegistryAccess registries = helper.getLevel().registryAccess();
            TileEntityMekanism awake = helper.getBlockEntity(positions.getFirst(), TileEntityMekanism.class);
            TileEntityMekanism normal = helper.getBlockEntity(positions.getLast(), TileEntityMekanism.class);
            CompoundTag expected = awake.saveWithoutMetadata(registries), actual = normal.saveWithoutMetadata(registries);
            if (!expected.equals(actual) || awake.getActive() != normal.getActive()) {
                helper.fail(this + " is different: expected active " + awake.getActive() + " " + expected + " but got " + normal.getActive() + " " + actual);
            }
            if (awake.getActive()) {
                ticksActive++;
                if (!wasActive) {
                    starts++;
                }
            }
            wasActive = awake.getActive();
            if (--untilEvent <= 0) {
                //Mostly short waits, sometimes long enough for the regular check after some time
                untilEvent = events == 0 ? 100 : 1 + random.nextInt(random.nextInt(5) == 0 ? 250 : 25);
                //Random changes alone often leave a machine that can't do anything for the rest of the test
                boolean startWork = events == 0 || random.nextInt(4) == 0;
                events++;
                long eventSeed = random.nextLong();
                for (BlockPos pos : positions) {
                    change(pos, startWork, RandomSource.create(eventSeed), registries);
                }
            }
            if (powered) {
                fillEnergy(awake);
                fillEnergy(normal);
            }
            awake.markForSave();
        }

        private void change(BlockPos pos, boolean startWork, RandomSource random, RegistryAccess registries) {
            TileEntityMekanism tile = helper.getBlockEntity(pos, TileEntityMekanism.class);
            if (startWork) {
                tile.setControlType(RedstoneControl.DISABLED);
                powered = true;
                work.accept(tile);
                return;
            }
            switch (random.nextInt(10)) {
                case 0 -> {
                    powered = false;
                    tile.getEnergyContainer().setEnergy(random.nextBoolean() ? 0 : random.nextInt(2_000), null);
                }
                case 1 -> tile.setControlType(random.nextBoolean() ? RedstoneControl.DISABLED : RedstoneControl.HIGH);
                case 2 -> helper.setBlock(pos.below(), random.nextBoolean() ? Blocks.REDSTONE_BLOCK : Blocks.STONE);
                case 3 -> tile.getComponent().addUpgrades(registries, registries.getOrThrow(random.nextBoolean() ? UpgradeIds.SPEED : UpgradeIds.ENERGY), 1);
                case 4, 5 -> powered = true;
                default -> event.accept(tile, random);
            }
        }

        @Override
        public String toString() {
            return machine.getBlock().getDescriptionId() + " after event " + events + ", seed " + seed;
        }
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
                slot.setContents(ItemResource.of(Items.RAW_IRON), 2, null);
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
            slot.setContents(ItemResource.of(item), random.nextInt(4) == 0 ? 64 : 1 + random.nextInt(3), null);
        }
    }
}
