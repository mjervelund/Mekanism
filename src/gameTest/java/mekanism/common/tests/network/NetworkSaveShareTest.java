package mekanism.common.tests.network;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import mekanism.api.SerializationConstants;
import mekanism.api.chemical.ChemicalIds;
import mekanism.api.chemical.ChemicalResource;
import mekanism.api.resource.LargeResourceStack;
import mekanism.api.functions.ConstantPredicates;
import mekanism.common.content.network.ChemicalNetwork;
import mekanism.common.content.network.EnergyNetwork;
import mekanism.common.content.network.FluidNetwork;
import mekanism.common.content.network.transmitter.BufferedTransmitter;
import mekanism.common.lib.transmitter.DynamicBufferedNetwork;
import mekanism.common.lib.transmitter.TransmitterNetworkRegistry;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tests.MekanismTests;
import mekanism.common.tests.helpers.MekGameTestHelper;
import mekanism.common.tests.network.CableSaveShareTest.ChunkUnloader;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.testframework.DynamicTest;
import net.neoforged.testframework.annotation.ForEachTest;
import net.neoforged.testframework.annotation.RegisterStructureTemplate;
import net.neoforged.testframework.annotation.TestHolder;
import net.neoforged.testframework.gametest.GameTest;
import net.neoforged.testframework.gametest.StructureTemplateBuilder;

/// Pipes, tubes and cables save a share of what their network stores. These tests check that all shares together are exactly what the network stores
/// when the contents change between a save and an unload in the same tick. That is what happens when the server stops right after a save, as the game
/// time no longer moves then.
@ForEachTest(groups = "network.transmitter.save_share")
public class NetworkSaveShareTest {

    private static final int LENGTH = 3 * 16;
    private static final int MIDDLE = LENGTH / 2;

    private static final String PIPES = MekanismTests.MODID + ":save_share_pipe_line";
    @RegisterStructureTemplate(PIPES)
    public static final Supplier<StructureTemplate> PIPE_TEMPLATE = StructureTemplateBuilder.lazy(LENGTH, 1, 1,
          builder -> builder.fill(0, 0, 0, LENGTH - 1, 0, 0, MekanismBlocks.BASIC_MECHANICAL_PIPE.defaultState())
    );
    private static final String TUBES = MekanismTests.MODID + ":save_share_tube_line";
    @RegisterStructureTemplate(TUBES)
    public static final Supplier<StructureTemplate> TUBE_TEMPLATE = StructureTemplateBuilder.lazy(LENGTH, 1, 1,
          builder -> builder.fill(0, 0, 0, LENGTH - 1, 0, 0, MekanismBlocks.BASIC_PRESSURIZED_TUBE.defaultState())
    );
    private static final String CABLES = MekanismTests.MODID + ":save_share_cables";
    @RegisterStructureTemplate(CABLES)
    public static final Supplier<StructureTemplate> CABLE_TEMPLATE = StructureTemplateBuilder.lazy(LENGTH, 1, 1,
          builder -> builder.fill(0, 0, 0, LENGTH - 1, 0, 0, MekanismBlocks.BASIC_UNIVERSAL_CABLE.defaultState())
    );

    @GameTest(template = PIPES, setupTicks = SharedConstants.TICKS_PER_SECOND, batch = "save_share_3")
    @TestHolder(description = "Tests that pipes save and take exactly what their network stores if it changed after a save in the same tick.")
    public static void pipesChangedAfterSave(final MekGameTestHelper helper) {
        changedAfterSave(helper);
    }

    @GameTest(template = TUBES, setupTicks = SharedConstants.TICKS_PER_SECOND, batch = "save_share_4")
    @TestHolder(description = "Tests that tubes save and take exactly what their network stores if it changed after a save in the same tick.")
    public static void tubesChangedAfterSave(final MekGameTestHelper helper) {
        changedAfterSave(helper);
    }

    @GameTest(template = CABLES, setupTicks = SharedConstants.TICKS_PER_SECOND, batch = "save_share_5")
    @TestHolder(description = "Tests that cables save and take exactly what their network stores if it changed after a save in the same tick.")
    public static void cablesChangedAfterSave(final MekGameTestHelper helper) {
        changedAfterSave(helper);
    }

    private static void changedAfterSave(MekGameTestHelper helper) {
        long capacity = network(helper, 0).getCapacity();
        //Emptied almost (less left than a single share), a bit, completely; filled further
        long[] changed = {capacity / 1_000, capacity / 2 - 7, 0, capacity - 5};
        var sequence = helper.startSequence();
        for (long contents : changed) {
            sequence = sequence.thenExecute(() -> {
                setContents(network(helper, 0), capacity / 2, false);
                saveAll(helper);
                setContents(network(helper, 0), contents, false);
                unloadAll(helper, contents, false);
                reform(helper);
            }).thenExecuteAfter(5, () -> helper.assertValueEqual(amount(network(helper, 0)), contents, "contents after the network formed again"));
        }
        sequence.thenSucceed();
    }

    @GameTest(template = PIPES, setupTicks = SharedConstants.TICKS_PER_SECOND, batch = "save_share_6")
    @TestHolder(description = "Tests that pipes don't save the old fluid if their network holds another one since a save in the same tick.")
    public static void otherFluidAfterSave(final MekGameTestHelper helper) {
        helper.startSequence()
              .thenExecute(() -> {
                  long capacity = network(helper, 0).getCapacity();
                  setContents(network(helper, 0), capacity / 2, false);
                  saveAll(helper);
                  setContents(network(helper, 0), 0, false);
                  setContents(network(helper, 0), capacity / 3, true);
                  unloadAll(helper, capacity / 3, true);
              })
              .thenSucceed();
    }

    @GameTest(template = PIPES, setupTicks = SharedConstants.TICKS_PER_SECOND, batch = "save_share_7")
    @TestHolder(description = "Tests that the chunks of a pipe network are saved again if its contents change after a save in the same tick, and for the final save.")
    public static void markedAgainAfterSave(final MekGameTestHelper helper) {
        helper.startSequence()
              .thenExecute(() -> {
                  long capacity = network(helper, 0).getCapacity();
                  setContents(network(helper, 0), capacity / 2, false);
                  saveAll(helper);
                  setContents(network(helper, 0), capacity / 3, false);
                  assertUnsaved(helper, "after the contents changed in the tick of the save");
              })
              .thenExecuteAfter(2, () -> {
                  saveAll(helper);
                  TransmitterNetworkRegistry.prepareFinalSave();
                  assertUnsaved(helper, "for the final save");
              })
              .thenSucceed();
    }

    @GameTest(template = PIPES, setupTicks = SharedConstants.TICKS_PER_SECOND, timeoutTicks = 15 * SharedConstants.TICKS_PER_SECOND, batch = "save_share_8")
    @TestHolder(description = "Tests that a chunk of pipes unloads and stores its share if the network was drained after a save in the same tick.")
    public static void pipesUnloadAfterDrain(final DynamicTest test) {
        unloadMiddle(test, false);
    }

    @GameTest(template = TUBES, setupTicks = SharedConstants.TICKS_PER_SECOND, timeoutTicks = 15 * SharedConstants.TICKS_PER_SECOND, batch = "save_share_9")
    @TestHolder(description = "Tests that a chunk of tubes unloads and stores its share if the network was drained after a save in the same tick.")
    public static void tubesUnloadAfterDrain(final DynamicTest test) {
        unloadMiddle(test, false);
    }

    @GameTest(template = CABLES, setupTicks = SharedConstants.TICKS_PER_SECOND, timeoutTicks = 15 * SharedConstants.TICKS_PER_SECOND, batch = "save_share_10")
    @TestHolder(description = "Tests that a chunk of cables unloads and stores its share if the network was drained after a save in the same tick.")
    public static void cablesUnloadAfterDrain(final DynamicTest test) {
        unloadMiddle(test, false);
    }

    @GameTest(template = PIPES, setupTicks = SharedConstants.TICKS_PER_SECOND, timeoutTicks = 15 * SharedConstants.TICKS_PER_SECOND, batch = "save_share_11")
    @TestHolder(description = "Tests that a chunk of pipes stores the share its pipes take if the contents change after it became inaccessible.")
    public static void pipesInaccessibleThenUnloaded(final DynamicTest test) {
        unloadMiddle(test, true);
    }

    /// Unloads the middle chunk of the line for real. What it stored on disk and what the loaded transmitters hold must be what the network held.
    ///
    /// Everything up to loading the chunk again happens in one tick: the unload bypasses the ticket system, so the server crashes if anything else
    /// (such as a multiblock that another test left next to the line) asks for a block of the chunk in the meantime.
    private static void unloadMiddle(DynamicTest test, boolean inaccessibleFirst) {
        final ChunkUnloader unloader = new ChunkUnloader();
        test.eventListeners().forge().addListener((final ChunkEvent.Unload event) -> unloader.onChunkEvent(event, false));

        test.onGameTest(MekGameTestHelper.class, helper -> helper.startSequence()
              .thenExecute(() -> {
                  DynamicBufferedNetwork<?, ?, ?, ?> network = network(helper, 0);
                  ChunkPos middle = chunkOf(helper, MIDDLE);
                  setContents(network, network.getCapacity() / 2, false);
                  saveAll(helper);
                  DistanceManager distanceManager = helper.getChunkMap().getDistanceManager();
                  ChunkHolder holder = distanceManager.getChunk(middle.pack());
                  int ticketLevel = holder.getTicketLevel();
                  if (inaccessibleFirst) {
                      distanceManager.updateChunkScheduling(middle.pack(), MekGameTestHelper.INACCESSIBLE_LEVEL, holder, ticketLevel);
                  }
                  //Leaves less than the share of the middle chunk
                  long expected = network.getCapacity() / 50;
                  setContents(network, expected, false);
                  if (inaccessibleFirst) {
                      //The end of the tick
                      TransmitterNetworkRegistry.onTick(new ServerTickEvent.Post(ConstantPredicates.ALWAYS_TRUE, helper.getLevel().getServer()));
                  }
                  unloader.unload(helper, middle);
                  waitUntil(() -> {
                      helper.getChunkMap().processUnloads(ConstantPredicates.ALWAYS_TRUE);
                      return !unloader.isLoaded();
                  });
                  boolean unloaded = !unloader.isLoaded();
                  long loaded = 0;
                  Set<DynamicBufferedNetwork<?, ?, ?, ?>> networks = new ReferenceOpenHashSet<>();
                  for (int x = 0; x < LENGTH; x++) {
                      if (!chunkOf(helper, x).equals(middle)) {
                          DynamicBufferedNetwork<?, ?, ?, ?> loadedNetwork = network(helper, x);
                          if (networks.add(loadedNetwork)) {
                              loaded += amount(loadedNetwork);
                          }
                      }
                  }
                  //Note: Retried until it matches, as the chunk's last save is written in the background
                  long wanted = expected - loaded;
                  waitUntil(() -> savedInChunk(helper, middle) == wanted);
                  long onDisk = savedInChunk(helper, middle);
                  unloader.level = ticketLevel;
                  unloader.load(helper);

                  helper.assertTrue(unloaded, "Expected the chunk to unload");
                  helper.assertValueEqual(onDisk + loaded, expected, "stored in the unloaded chunk (" + onDisk + ") plus in the loaded networks (" + loaded + ")");
                  if (onDisk == 0) {
                      helper.fail("Expected the unloaded chunk to store something");
                  }
              })
              //The end of the test touches the chunk
              .thenWaitUntil(() -> {
                  ChunkPos chunk = unloader.chunk;
                  if (helper.getLevel().getChunkSource().getChunkNow(chunk.x(), chunk.z()) == null) {
                      unloader.load(helper);
                      helper.fail("Chunk " + chunk + " has not been loaded again yet");
                  }
              })
              .thenSucceed()
        );
    }

    /// Waits up to five seconds without letting the server tick.
    private static void waitUntil(BooleanSupplier condition) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < end) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
    }

    /// Does what a stopping server does with every chunk of the line, in the same tick: save it, then let its transmitters take their share.
    private static void unloadAll(MekGameTestHelper helper, long expected, boolean other) {
        TransmitterNetworkRegistry.prepareFinalSave();
        DynamicBufferedNetwork<?, ?, ?, ?> network = network(helper, 0);
        long saved = 0;
        for (long chunk : chunks(helper)) {
            List<TileEntityTransmitter> tiles = new ArrayList<>();
            for (int x = 0; x < LENGTH; x++) {
                if (chunkOf(helper, x).pack() == chunk) {
                    tiles.add(tile(helper, x));
                }
            }
            for (TileEntityTransmitter tile : tiles) {
                CompoundTag data = tile.saveWithoutMetadata(helper.getLevel().registryAccess());
                long amount = savedAmount(data);
                if (other && amount > 0 && !data.getCompoundOrEmpty(SerializationConstants.STORED).toString().contains("lava")) {
                    helper.fail("Saved the fluid from before: " + data.getCompoundOrEmpty(SerializationConstants.STORED));
                }
                saved += amount;
            }
            for (TileEntityTransmitter tile : tiles) {
                tile.getTransmitter().validateAndTakeShare(null);
            }
            for (TileEntityTransmitter tile : tiles) {
                BufferedTransmitter<?, ?, ?, ?> transmitter = (BufferedTransmitter<?, ?, ?, ?>) tile.getTransmitter();
                helper.assertValueEqual(savedAmount(tile.saveWithoutMetadata(helper.getLevel().registryAccess())), amountOf(transmitter.getShare()),
                      "what a transmitter saves after it took its share");
            }
        }
        helper.assertValueEqual(saved, expected, "saved by all transmitters together");
        helper.assertValueEqual(amount(network), 0L, "left in the network");
    }

    private static void reform(MekGameTestHelper helper) {
        TransmitterNetworkRegistry.invalidateTransmitter(tile(helper, 0).getTransmitter());
    }

    private static TileEntityTransmitter tile(MekGameTestHelper helper, int x) {
        return helper.getBlockEntity(new BlockPos(x, 0, 0), TileEntityTransmitter.class);
    }

    private static DynamicBufferedNetwork<?, ?, ?, ?> network(MekGameTestHelper helper, int x) {
        if (tile(helper, x).getTransmitter().getTransmitterNetwork() instanceof DynamicBufferedNetwork<?, ?, ?, ?> network) {
            return network;
        }
        throw helper.assertionException("Transmitter " + x + " has no network");
    }

    private static void setContents(DynamicBufferedNetwork<?, ?, ?, ?> network, long amount, boolean other) {
        switch (network) {
            case EnergyNetwork energy -> energy.energyContainer.setEnergy(amount, null);
            case FluidNetwork fluid -> fluid.getContainer().setContents(FluidResource.of(other ? Fluids.LAVA : Fluids.WATER), amount, null);
            case ChemicalNetwork chemical -> chemical.getContainer().setContents(ChemicalResource.of(network.getWorld().registryAccess().getOrThrow(ChemicalIds.HYDROGEN)), amount, null);
            default -> throw new IllegalArgumentException(network.toString());
        }
    }

    private static long amount(DynamicBufferedNetwork<?, ?, ?, ?> network) {
        return amountOf(network.getBuffer());
    }

    private static long amountOf(Object buffer) {
        return buffer instanceof LargeResourceStack<?> stack ? stack.amount() : (Long) buffer;
    }

    private static long savedAmount(CompoundTag data) {
        return data.getLongOr(SerializationConstants.ENERGY, 0) + data.getCompoundOrEmpty(SerializationConstants.STORED).getLongOr(SerializationConstants.AMOUNT, 0);
    }

    private static long savedInChunk(MekGameTestHelper helper, ChunkPos chunk) {
        CompoundTag data = helper.getChunkMap().read(chunk).join().orElse(null);
        if (data == null) {
            throw helper.assertionException("No saved data for chunk " + chunk);
        }
        Set<BlockPos> line = new HashSet<>();
        for (int x = 0; x < LENGTH; x++) {
            line.add(helper.absolutePos(new BlockPos(x, 0, 0)));
        }
        long amount = 0;
        for (Tag tag : data.getListOrEmpty("block_entities")) {
            //Note: Only the line itself, other tests may have left machines that store something in the same chunk
            if (tag instanceof CompoundTag blockEntity && line.contains(new BlockPos(blockEntity.getIntOr("x", 0), blockEntity.getIntOr("y", 0), blockEntity.getIntOr("z", 0)))) {
                amount += savedAmount(blockEntity);
            }
        }
        return amount;
    }

    private static ChunkPos chunkOf(MekGameTestHelper helper, int x) {
        return ChunkPos.containing(helper.absolutePos(new BlockPos(x, 0, 0)));
    }

    private static LongSet chunks(MekGameTestHelper helper) {
        LongSet chunks = new LongLinkedOpenHashSet();
        for (int x = 0; x < LENGTH; x++) {
            chunks.add(chunkOf(helper, x).pack());
        }
        return chunks;
    }

    private static LevelChunk chunk(MekGameTestHelper helper, long pos) {
        return helper.getLevel().getChunk(ChunkPos.getX(pos), ChunkPos.getZ(pos));
    }

    /// Marks and saves the chunks of the line, like an autosave does with chunks that changed.
    private static void saveAll(MekGameTestHelper helper) {
        for (long pos : chunks(helper)) {
            chunk(helper, pos).markUnsaved();
        }
        helper.getLevel().getChunkSource().save(false);
    }

    private static void assertUnsaved(MekGameTestHelper helper, String when) {
        for (long pos : chunks(helper)) {
            if (!chunk(helper, pos).isUnsaved()) {
                helper.fail("Chunk " + ChunkPos.unpack(pos) + " is not marked for saving " + when);
            }
        }
    }
}
