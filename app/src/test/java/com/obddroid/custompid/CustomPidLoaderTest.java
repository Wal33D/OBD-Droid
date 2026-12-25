package com.obddroid.custompid;

import static org.junit.Assert.assertEquals;

import com.obddroid.connection.LinkService;
import com.obddroid.connection.ObdLink.CustomValue;
import com.obddroid.link.value.ValueKey;
import com.obddroid.ui.model.ValueKeys;
import com.obddroid.ui.settings.ValueChoices;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;

/**
 * When the saved custom PIDs reach the value store (obd-6mg): the lists in Settings offer what the
 * store holds, so they must not depend on Live Data having been opened.
 */
public class CustomPidLoaderTest {

    private static final int BOOST = CustomPidIntegration.FIRST_CUSTOM_PID;
    private static final int OIL = BOOST + 1;

    /** The saved custom PIDs. */
    private final List<CustomPid> saved = new ArrayList<>();
    private final Queue<Runnable> background = new ArrayDeque<>();
    private boolean databaseFails;
    private int loads;
    /** Runs once in the middle of a load, after the saved custom PIDs were read. */
    private Runnable duringLoad = () -> { };

    private final CustomPidLoader loader = new CustomPidLoader(this::load, background::add);

    private void load() {
        loads++;
        if (databaseFails) {
            throw new IllegalStateException("cannot open the database");
        }
        List<CustomValue> values = CustomPidIntegration.toCustomValues(saved);
        Runnable meanwhile = duringLoad;
        duringLoad = () -> { };
        meanwhile.run();
        LinkService.get().setCustomValues(values);
    }

    private void runBackground() {
        while (!background.isEmpty()) {
            background.remove().run();
        }
    }

    private static CustomPid pid(String name, int reservedPid) {
        CustomPid pid = new CustomPid(name, "221634", "A", "kPa");
        pid.setReservedPid(reservedPid);
        return pid;
    }

    /** The labels of the custom values the lists in Settings offer. */
    private static List<String> offered() {
        List<String> labels = new ArrayList<>();
        for (ValueChoices.Choice choice : ValueChoices.of(LinkService.get().values()).choices()) {
            ValueKey key = ValueKeys.tryParse(choice.key());
            if (key != null && key.pid() >= BOOST) {
                labels.add(choice.label());
            }
        }
        return labels;
    }

    @After
    public void clearTheSharedStore() {
        LinkService.get().setCustomValues(Collections.<CustomValue>emptyList());
    }

    @Test
    public void settingsOffersTheCustomValuesAfterAppStart() {
        saved.add(pid("Boost", BOOST));
        loader.reload();
        assertEquals("nothing is loaded on the caller's thread", 0, loads);

        runBackground();
        assertEquals(Collections.singletonList("Boost"), offered());
    }

    @Test
    public void anEditUpdatesTheOfferedValues() {
        saved.add(pid("Boost", BOOST));
        loader.reload();
        runBackground();

        saved.set(0, pid("Boost, front", BOOST));
        saved.add(pid("Oil", OIL));
        loader.reload();
        runBackground();
        assertEquals(Arrays.asList("Boost, front", "Oil"), offered());

        saved.remove(0);
        loader.reload();
        runBackground();
        assertEquals(Collections.singletonList("Oil"), offered());
    }

    @Test
    public void aScreenThatOpensBeforeTheBackgroundLoadRanLoadsAtOnce() {
        saved.add(pid("Boost", BOOST));
        loader.reload();

        loader.ensureLoaded();
        assertEquals(Collections.singletonList("Boost"), offered());

        runBackground();
        assertEquals("the background load has nothing left to do", 1, loads);
    }

    @Test
    public void aScreenDoesNotLoadAgainWhatIsLoaded() {
        loader.reload();
        runBackground();
        loader.ensureLoaded();
        loader.ensureLoaded();
        assertEquals(1, loads);
    }

    @Test
    public void aFailedLoadIsTriedAgainWhenAScreenOpens() {
        saved.add(pid("Boost", BOOST));
        databaseFails = true;
        loader.reload();
        runBackground();
        loader.ensureLoaded();
        assertEquals(2, loads);
        assertEquals(Collections.<String>emptyList(), offered());

        databaseFails = false;
        loader.ensureLoaded();
        assertEquals(Collections.singletonList("Boost"), offered());
    }

    @Test
    public void aFailedLoadAfterAnEditKeepsTheValuesAsTheyWere() {
        saved.add(pid("Boost", BOOST));
        loader.reload();
        runBackground();

        saved.add(pid("Oil", OIL));
        databaseFails = true;
        loader.reload();
        runBackground();
        assertEquals(Collections.singletonList("Boost"), offered());

        databaseFails = false;
        loader.ensureLoaded();
        assertEquals(Arrays.asList("Boost", "Oil"), offered());
    }

    @Test
    public void aChangeDuringALoadIsLoadedAfterIt() {
        saved.add(pid("Boost", BOOST));
        duringLoad = () -> {
            saved.add(pid("Oil", OIL));
            loader.reload();
        };
        loader.reload();
        runBackground();
        assertEquals(Arrays.asList("Boost", "Oil"), offered());
        assertEquals(2, loads);
    }
}
