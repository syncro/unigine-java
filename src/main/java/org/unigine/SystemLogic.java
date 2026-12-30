package org.unigine;

import org.unigine.ffi.Abi;
import org.unigine.ffi.LogicPeer;

/**
 * Java implementation of {@code Unigine::SystemLogic}: override the callbacks you need. An exception thrown by a callback
 * stops the engine loop and is rethrown from {@link Engine#main} or {@link Engine#iterate}.
 */
public abstract class SystemLogic {
    private LogicPeer peer;

    public void init() throws Exception {}
    public void update() throws Exception {}
    public void postUpdate() throws Exception {}
    public void shutdown() throws Exception {}

    final synchronized LogicPeer peer() {
        if (peer == null) peer = new LogicPeer(Abi.SYSTEM_LOGIC_SIZE)
                .on(Abi.SLOT_SystemLogic_init, this::init)
                .on(Abi.SLOT_SystemLogic_update, () -> { NativeObject.drainReleased(); update(); })
                .on(Abi.SLOT_SystemLogic_postUpdate, this::postUpdate)
                .on(Abi.SLOT_SystemLogic_shutdown, this::shutdown);
        return peer;
    }
}
