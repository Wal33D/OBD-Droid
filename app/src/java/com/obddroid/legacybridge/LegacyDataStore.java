package com.obddroid.legacybridge;

import com.obddroid.common.ProcessVariables.ProcessVar;
import com.obddroid.common.ProcessVariables.PvChangeEvent;
import com.obddroid.common.ProcessVariables.PvList;
import com.obddroid.common.ProcessVariables.TypedPvList;
import com.obddroid.connection.LinkService;
import com.obddroid.obd.ObdProt;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * The old engine's per-service value lists, which {@link ObdProt}'s PidPvs, VidPvs, TidPvs and
 * tCodes mirror into, and its freeze frames by frame number. Formerly
 * {@code services/ObdDataService}; moved here because only the old engine and the screens still
 * on it use these lists. The value changes of services 01, 08 and 09 are forwarded into the
 * app's value store ({@link LegacyValueForwarder}), which is what OBD-Droid's own code reads.
 * Deleted with the old engine (P5).
 */
public final class LegacyDataStore {

    private static final Logger log = Logger.getLogger(LegacyDataStore.class.getName());

    private static final int[] SERVICES = {
        ObdProt.OBD_SVC_DATA,
        ObdProt.OBD_SVC_FREEZEFRAME,
        ObdProt.OBD_SVC_READ_CODES,
        ObdProt.OBD_SVC_PENDINGCODES,
        ObdProt.OBD_SVC_PERMACODES,
        ObdProt.OBD_SVC_VEH_INFO,
        ObdProt.OBD_SVC_CTRL_MODE,
    };

    /** The services whose values are forwarded into the value store. */
    private static final int[] FORWARDED = {
        ObdProt.OBD_SVC_DATA,
        ObdProt.OBD_SVC_CTRL_MODE,
        ObdProt.OBD_SVC_VEH_INFO,
    };

    private static LegacyDataStore instance;

    private final Map<Integer, TypedPvList<Object, ProcessVar>> serviceStores = new ConcurrentHashMap<>();
    private final Map<Integer, TypedPvList<Object, ProcessVar>> freezeFrameStores = new ConcurrentHashMap<>();

    public static synchronized LegacyDataStore getInstance() {
        if (instance == null) {
            instance = new LegacyDataStore();
        }
        return instance;
    }

    private LegacyDataStore() {
        for (int service : SERVICES) {
            serviceStores.put(service, new TypedPvList<>());
        }
        for (int service : FORWARDED) {
            new LegacyValueForwarder(service, LinkService.get().values()).attach(serviceStores.get(service));
        }
    }

    /** The old engine received a response for this service and PID. */
    public synchronized void onDataReceived(int service, int pid, byte[] data) {
        log.fine("Data received for service " + service + ", PID " + pid);
        if (!serviceStores.containsKey(service)) {
            serviceStores.put(service, new TypedPvList<>());
        }
    }

    public void clearService(int service) {
        TypedPvList<Object, ProcessVar> store = serviceStores.get(service);
        if (store != null) {
            store.clear();
        }
        // freeze frames persist until cleared explicitly
    }

    /** The list for a service, never null. */
    public PvList getDataForService(int service) {
        TypedPvList<Object, ProcessVar> data = serviceStores.get(service);
        return data != null ? data : new TypedPvList<>();
    }

    /** The list for a service, or null for a service the old engine has not used. */
    public TypedPvList<Object, ProcessVar> getTypedStoreForService(int service) {
        return serviceStores.get(service);
    }

    /**
     * The values of a freeze frame: the frame's own list, else the general freeze frame list,
     * else a copy of the live data.
     */
    public PvList getFreezeFrameData(int frame) {
        TypedPvList<Object, ProcessVar> frameData = freezeFrameStores.get(frame);
        if (frameData != null && !frameData.isEmpty()) {
            return frameData;
        }
        TypedPvList<Object, ProcessVar> serviceData = serviceStores.get(ObdProt.OBD_SVC_FREEZEFRAME);
        if (serviceData != null && !serviceData.isEmpty()) {
            return serviceData;
        }
        TypedPvList<Object, ProcessVar> liveData = serviceStores.get(ObdProt.OBD_SVC_DATA);
        if (liveData != null && !liveData.isEmpty()) {
            TypedPvList<Object, ProcessVar> copy = new TypedPvList<>();
            copy.putAll(liveData, PvChangeEvent.PV_ADDED, false);
            return copy;
        }
        return new TypedPvList<>();
    }

    @SuppressWarnings("unchecked")
    public void storeFreezeFrameData(int frame, PvList data) {
        if (data instanceof TypedPvList) {
            freezeFrameStores.put(frame, (TypedPvList<Object, ProcessVar>) data);
        } else {
            TypedPvList<Object, ProcessVar> typed = new TypedPvList<>();
            typed.putAll(data, PvChangeEvent.PV_ADDED, false);
            freezeFrameStores.put(frame, typed);
        }
    }

    /** Copies the live data into the general freeze frame list (when fault codes are found). */
    public void initializeFreezeFrameData() {
        TypedPvList<Object, ProcessVar> liveData = serviceStores.get(ObdProt.OBD_SVC_DATA);
        TypedPvList<Object, ProcessVar> freezeData = serviceStores.get(ObdProt.OBD_SVC_FREEZEFRAME);
        if (liveData != null && !liveData.isEmpty() && freezeData != null) {
            freezeData.putAll(liveData, PvChangeEvent.PV_ADDED, false);
        }
    }

    public void clearAllCaches() {
        freezeFrameStores.clear();
    }
}
