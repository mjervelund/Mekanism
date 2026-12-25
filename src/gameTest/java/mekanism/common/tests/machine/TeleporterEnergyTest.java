package mekanism.common.tests.machine;

import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tile.TileEntityTeleporter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.Level;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

@ForEachTest(groups = "machine.teleporter")
public class TeleporterEnergyTest {

    @GameTest
    @TestHolder(description = "Tests that a full teleporter holds enough energy for a trip to another dimension, and for one of ten thousand blocks.")
    public static void holdsEnoughForATrip(final DynamicTest test) {
        test.registerGameTestTemplate(() -> StructureTemplateBuilder.withSize(3, 3, 3)
              .set(0, 0, 0, MekanismBlocks.TELEPORTER.defaultState())
        );
        test.onGameTest(MekGameTestHelper.class, helper -> {
            long capacity = helper.getBlockEntity(0, 0, 0, TileEntityTeleporter.class).getEnergyContainer().getCapacityAsLong();
            Entity pig = helper.spawnWithNoFreeWill(EntityTypes.PIG, 1, 1, 1);
            BlockPos pos = pig.blockPosition();
            int nether = TileEntityTeleporter.calculateEnergyCost(pig, GlobalPos.of(Level.NETHER, new BlockPos(pos.getX() / 8, pos.getY(), pos.getZ() / 8)));
            helper.assertTrue(nether > 0 && nether <= capacity, "A trip to the nether costs " + nether + ", a full teleporter holds " + capacity);
            int far = TileEntityTeleporter.calculateEnergyCost(pig, GlobalPos.of(helper.getLevel().dimension(), pos.offset(10_000, 0, 0)));
            helper.assertTrue(far > 0 && far <= capacity, "A trip of 10,000 blocks costs " + far + ", a full teleporter holds " + capacity);
            helper.succeed();
        });
    }
}
