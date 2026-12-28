package mekanism.common.tests.qio;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Supplier;
import mekanism.api.security.SecurityMode;
import mekanism.common.content.qio.QIOFrequency;
import mekanism.common.content.qio.filter.QIOItemStackFilter;
import mekanism.common.lib.frequency.Frequency.FrequencyIdentity;
import mekanism.common.lib.frequency.FrequencyTypes;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.MekanismTests;
import mekanism.common.tests.helpers.QIOGameTestHelper;
import mekanism.common.tests.util.StructureBuilderUtils;
import mekanism.common.tile.qio.TileEntityQIOExporter;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.RegisterStructureTemplate;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

@ForEachTest(groups = "qio.exporter")
public class QIOExporterTest {

    private static final String DRIVE_EXPORTER_CHEST = MekanismTests.MODID + ":qio_drive_exporter_chest";
    //Drive array at (0,0,0), a chest at (1,0,0) and an exporter on top of it at (1,1,0)
    @RegisterStructureTemplate(DRIVE_EXPORTER_CHEST)
    public static final Supplier<StructureTemplate> DRIVE_EXPORTER_CHEST_TEMPLATE = StructureTemplateBuilder.lazy(2, 2, 1, builder -> builder
          .set(0, 0, 0, MekanismBlocks.QIO_DRIVE_ARRAY.defaultState(), StructureBuilderUtils.withDrive())
          .set(1, 0, 0, Blocks.CHEST.defaultBlockState())
          .set(1, 1, 0, MekanismBlocks.QIO_EXPORTER.defaultState())
    );

    @GameTest(template = DRIVE_EXPORTER_CHEST)
    @TestHolder(description = "Tests that a filterless (auto) exporter can empty item types without a ConcurrentModificationException.")
    public static void testFilterlessExportEmptiesTypes(final QIOGameTestHelper helper) {
        helper.startWithFrequency()
              .thenExecute(helper::addDrives)
              .thenExecute(frequency -> {
                  helper.testInsert(frequency, ItemResource.of(Items.STONE), 1, true);
                  helper.testInsert(frequency, ItemResource.of(Items.DIRT), 1, true);
                  helper.testInsert(frequency, ItemResource.of(Items.COBBLESTONE), 1, true);
                  TileEntityQIOExporter exporter = helper.getBlockEntity(1, 1, 0, TileEntityQIOExporter.class);
                  //Face up so that the block behind the exporter is the chest below it
                  exporter.setFacing(Direction.UP);
                  if (!exporter.getExportWithoutFilter()) {
                      exporter.toggleExportWithoutFilter();
                  }
                  //Without upgrades the exporter moves one type per operation. The first operation that empties a type used to throw a
                  // ConcurrentModificationException (and crash the server) when it advanced to the next type
                  for (int operation = 0; operation < 3; operation++) {
                      tryEject(helper, exporter, frequency);
                  }
                  helper.assertTrue(frequency.getTotalItemCount() == 0, "Expected the exporter to move every item out of the frequency, "
                                                                         + frequency.getTotalItemCount() + " left");
                  helper.assertTrue(frequency.getTotalItemTypes(false) == 0, "Expected no item types left in the frequency");
                  Container chest = helper.getBlockEntity(1, 0, 0, ChestBlockEntity.class);
                  int inChest = 0;
                  for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                      inChest += chest.getItem(slot).getCount();
                  }
                  helper.assertTrue(inChest == 3, "Expected 3 items in the chest, found " + inChest);
              }).thenSucceed();
    }

    private static final String DRIVE_EXPORTER_TRANSPORTER = MekanismTests.MODID + ":qio_drive_exporter_transporter";
    //Drive array at (0,0,0), an exporter at (1,1,0) on top of a transporter at (1,0,0) that leads into a barrel at (2,0,0)
    @RegisterStructureTemplate(DRIVE_EXPORTER_TRANSPORTER)
    public static final Supplier<StructureTemplate> DRIVE_EXPORTER_TRANSPORTER_TEMPLATE = StructureTemplateBuilder.lazy(3, 2, 1, builder -> builder
          .set(0, 0, 0, MekanismBlocks.QIO_DRIVE_ARRAY.defaultState(), StructureBuilderUtils.withDrive())
          .set(1, 0, 0, MekanismBlocks.BASIC_LOGISTICAL_TRANSPORTER.defaultState())
          .set(2, 0, 0, Blocks.BARREL.defaultBlockState())
          .set(1, 1, 0, MekanismBlocks.QIO_EXPORTER.defaultState())
    );

    @GameTest(template = DRIVE_EXPORTER_TRANSPORTER, setupTicks = SharedConstants.TICKS_PER_SECOND)
    @TestHolder(description = "Tests that an exporter with a filter for an item the frequency does not hold sends nothing into a transporter instead of throwing (#8697).")
    public static void testFilterForMissingItemIntoTransporter(final QIOGameTestHelper helper) {
        helper.startWithFrequency()
              .thenExecute(helper::addDrives)
              .thenExecute(frequency -> {
                  helper.testInsert(frequency, ItemResource.of(Items.DIRT), 1, true);
                  TileEntityQIOExporter exporter = helper.getBlockEntity(1, 1, 0, TileEntityQIOExporter.class);
                  exporter.setFacing(Direction.UP);
              })
              //Let the transporter notice that the exporter faces it now
              .thenIdle(5)
              .thenExecute(frequency -> {
                  TileEntityQIOExporter exporter = helper.getBlockEntity(1, 1, 0, TileEntityQIOExporter.class);
                  QIOItemStackFilter filter = new QIOItemStackFilter();
                  filter.setItemType(ItemResource.of(Items.STONE));
                  exporter.getFilterManager().addFilter(filter);
                  tryEject(helper, exporter, frequency);
                  helper.assertTrue(frequency.getStored(ItemResource.of(Items.DIRT)) == 1, "Expected the dirt to stay in the frequency");
                  //Make sure the setup reaches the transporter: an item the frequency does hold is sent
                  QIOItemStackFilter dirt = new QIOItemStackFilter();
                  dirt.setItemType(ItemResource.of(Items.DIRT));
                  exporter.getFilterManager().addFilter(dirt);
                  tryEject(helper, exporter, frequency);
                  helper.assertTrue(frequency.getStored(ItemResource.of(Items.DIRT)) == 0, "Expected the dirt to go into the transporter");
              }).thenSucceed();
    }

    @GameTest(template = DRIVE_EXPORTER_CHEST)
    @TestHolder(description = "Tests that a deleted frequency is gone for a block at once, not only after the block ticked (#8698).")
    public static void testDeletedFrequencyIsNotReturned(final QIOGameTestHelper helper) {
        helper.startSequence().thenExecute(() -> {
            TileEntityQIOExporter exporter = helper.getBlockEntity(1, 1, 0, TileEntityQIOExporter.class);
            UUID owner = UUID.randomUUID();
            FrequencyIdentity identity = new FrequencyIdentity("deleted_frequency_test", SecurityMode.PUBLIC, owner);
            exporter.setFrequency(FrequencyTypes.QIO, identity, owner);
            helper.assertTrue(exporter.getFrequency(FrequencyTypes.QIO) != null, "Expected the exporter to have a frequency");
            FrequencyTypes.QIO.getLookup(identity, owner).remove(identity.key(), owner);
            helper.assertTrue(exporter.getFrequency(FrequencyTypes.QIO) == null, "Expected no frequency right after it was deleted");
        }).thenSucceed();
    }

    private static void tryEject(QIOGameTestHelper helper, TileEntityQIOExporter exporter, QIOFrequency frequency) {
        try {
            Method tryEject = TileEntityQIOExporter.class.getDeclaredMethod("tryEject", ServerLevel.class, QIOFrequency.class);
            tryEject.setAccessible(true);
            tryEject.invoke(exporter, helper.getLevel(), frequency);
        } catch (InvocationTargetException e) {
            helper.fail("Exporter threw " + e.getCause());
        } catch (ReflectiveOperationException e) {
            helper.fail("Could not call tryEject: " + e);
        }
    }
}
