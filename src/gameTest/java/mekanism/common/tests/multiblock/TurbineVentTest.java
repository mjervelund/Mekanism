package mekanism.common.tests.multiblock;

import mekanism.api.chemical.ChemicalIds;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.util.ChemicalUtils;
import mekanism.generators.common.content.turbine.TurbineMultiblockData;
import mekanism.generators.common.registries.GeneratorsBlocks;
import mekanism.generators.common.tile.turbine.TileEntityTurbineCasing;
import mekanism.generators.common.tile.turbine.TileEntityTurbineRotor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

@ForEachTest(groups = "multiblock.turbine")
public class TurbineVentTest {

    private static final int SIZE = 5;
    //Frame block we break and replace to force the turbine to form again once the rotor has a blade
    private static final int REFORM_X = 0, REFORM_Y = 2, REFORM_Z = 2;

    private static boolean isOnBoundary(int coord) {
        return coord == 0 || coord == SIZE - 1;
    }

    /// Smallest valid turbine: 5x5x5 casing, one rotor (y1), rotational complex with a ring of pressure dispersers (y2), coil above the complex
    /// and one saturating condenser (y3), one vent in the roof (y4). No valves, so the vent tank has nowhere to send its water.
    private static void registerTurbine(DynamicTest test) {
        test.registerGameTestTemplate(() -> {
            StructureTemplateBuilder builder = StructureTemplateBuilder.withSize(SIZE, SIZE, SIZE);
            BlockState casing = GeneratorsBlocks.TURBINE_CASING.defaultState();
            for (int x = 0; x < SIZE; x++) {
                for (int y = 0; y < SIZE; y++) {
                    for (int z = 0; z < SIZE; z++) {
                        if (isOnBoundary(x) || isOnBoundary(y) || isOnBoundary(z)) {
                            builder.set(x, y, z, casing);
                        }
                    }
                }
            }
            builder.set(1, SIZE - 1, 1, GeneratorsBlocks.TURBINE_VENT.defaultState());
            builder.set(2, 1, 2, GeneratorsBlocks.TURBINE_ROTOR.defaultState());
            for (int x = 1; x <= 3; x++) {
                for (int z = 1; z <= 3; z++) {
                    builder.set(x, 2, z, x == 2 && z == 2 ? GeneratorsBlocks.ROTATIONAL_COMPLEX.defaultState() : MekanismBlocks.PRESSURE_DISPERSER.defaultState());
                }
            }
            builder.set(2, 3, 2, GeneratorsBlocks.ELECTROMAGNETIC_COIL.defaultState());
            builder.set(1, 3, 1, GeneratorsBlocks.SATURATING_CONDENSER.defaultState());
            return builder;
        });
    }

    private static TurbineMultiblockData formedTurbine(MekGameTestHelper helper) {
        TurbineMultiblockData multiblock = helper.getBlockEntity(0, 0, 0, TileEntityTurbineCasing.class).getMultiblock();
        helper.assertTrue(multiblock.isFormed(), "Expected the turbine to be formed");
        return multiblock;
    }

    private static void addBladeAndReform(MekGameTestHelper helper) {
        helper.getBlockEntity(2, 1, 2, TileEntityTurbineRotor.class).addBlade(helper.getLevel(), true);
    }

    private static void fillSteam(MekGameTestHelper helper, TurbineMultiblockData multiblock) {
        multiblock.chemicalTank.setContents(ChemicalUtils.getResource(helper.getLevel().registryAccess(), ChemicalIds.STEAM),
              multiblock.getSteamCapacity(), null);
    }

    private static void runTurbine(final DynamicTest test, boolean ventFull) {
        registerTurbine(test);
        long[] steamBefore = new long[1];
        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenExecute(() -> addBladeAndReform(helper))
              .thenExecuteAfter(2, () -> helper.setBlock(REFORM_X, REFORM_Y, REFORM_Z, Blocks.AIR))
              .thenExecuteAfter(2, () -> helper.setBlock(REFORM_X, REFORM_Y, REFORM_Z, GeneratorsBlocks.TURBINE_CASING.defaultState()))
              .thenWaitUntil(() -> formedTurbine(helper))
              .thenExecute(() -> {
                  TurbineMultiblockData multiblock = formedTurbine(helper);
                  fillSteam(helper, multiblock);
                  if (ventFull) {
                      multiblock.ventTank.setContents(FluidResource.of(Fluids.WATER), multiblock.ventTank.capacityAsLong(FluidResource.of(Fluids.WATER)), null);
                  }
                  steamBefore[0] = multiblock.chemicalTank.amountAsLong();
              })
              .thenExecuteAfter(5, () -> {
                  TurbineMultiblockData multiblock = formedTurbine(helper);
                  long energy = multiblock.energyContainer().getAmountAsLong();
                  long steam = multiblock.chemicalTank.amountAsLong();
                  helper.assertTrue(energy > 0, "Expected the turbine to generate energy (vent tank " + (ventFull ? "full" : "empty") + "), energy " + energy
                                                + ", steam " + steam + " of " + steamBefore[0] + ", reported production " + multiblock.getProductionRate());
                  helper.assertTrue(steam < steamBefore[0], "Expected the turbine to use steam, steam " + steam + " of " + steamBefore[0]);
              })
              .thenSucceed()
        );
    }

    @GameTest
    @TestHolder(description = "Tests that a turbine with room in its vent tank turns steam into energy.")
    public static void generatesWithVentRoom(final DynamicTest test) {
        runTurbine(test, false);
    }

    /// A turbine whose condensed water cannot leave (vent tank full, e.g. a closed water loop whose boiler is full) stopped using steam and making
    /// energy entirely, while still reporting its full flow and production rate. Before the 26.3 transfer rewrite the vent tank was overwritten each
    /// tick and never held generation back; water that does not fit is lost, as it was then.
    @GameTest
    @TestHolder(description = "Tests that a turbine keeps generating when its vent tank is full.")
    public static void generatesWithFullVent(final DynamicTest test) {
        runTurbine(test, true);
    }
}
