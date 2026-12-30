package org.unigine;

import org.unigine.ffi.Abi;
import org.unigine.ffi.LogicPeer;

/**
 * Java implementation of {@code Unigine::WorldLogic}: override the callbacks you need. An exception thrown by a callback
 * stops the engine loop and is rethrown from {@link Engine#main} or {@link Engine#iterate}.
 */
public abstract class WorldLogic {
    private LogicPeer peer;

    public void init() throws Exception {}
    public void update() throws Exception {}
    public void postUpdate() throws Exception {}
    public void shutdown() throws Exception {}
    /** Runs on engine worker threads, in parallel with the frame. */
    public void updateAsyncThread(int id, int size) throws Exception {}
    /** Runs on engine worker threads while the main thread waits. */
    public void updateSyncThread(int id, int size) throws Exception {}
    /** Called at the fixed physics rate. */
    public void updatePhysics() throws Exception {}
    /** Called at the end of the frame, when all worker threads are done. */
    public void swap() throws Exception {}

    final synchronized LogicPeer peer() {
        if (peer == null) peer = new LogicPeer(Abi.WORLD_LOGIC_SIZE)
                .on(Abi.SLOT_WorldLogic_init, this::init)
                .on(Abi.SLOT_WorldLogic_update, this::update)
                .on(Abi.SLOT_WorldLogic_postUpdate, this::postUpdate)
                .on(Abi.SLOT_WorldLogic_shutdown, this::shutdown)
                .on(Abi.SLOT_WorldLogic_updateAsyncThread, this::updateAsyncThread)
                .on(Abi.SLOT_WorldLogic_updateSyncThread, this::updateSyncThread)
                .on(Abi.SLOT_WorldLogic_updatePhysics, this::updatePhysics)
                .on(Abi.SLOT_WorldLogic_swap, this::swap);
        return peer;
    }
}
