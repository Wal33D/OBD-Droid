package com.obddroid.link;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A request queued on a {@link VehicleLink} (spec C20): a {@link Future} with callbacks.
 *
 * <p>Cancelling a call that has not started removes it: it never reaches the adapter. Cancelling
 * a call in flight with {@code mayInterruptIfRunning} interrupts the link's I/O thread, so the
 * exchange in progress ends as {@link ObdError#CANCELLED} and the call's remaining exchanges are
 * not sent. One exception is a command that puts the adapter back as it was ({@code ATH0}
 * after a request with headers on, spec 4.5): it is still sent and its reply awaited, once the
 * adapter has finished with the exchange that was cut short. The other is an initialisation of an
 * adapter that reset itself (spec 9): it is finished first. Without
 * {@code mayInterruptIfRunning} the call finishes and its result is dropped.
 *
 * <p>The call that {@link VehicleLink#connect} returns is the connection being made: cancelled
 * in flight with {@code mayInterruptIfRunning}, it ends that connection as a disconnect does.
 *
 * <p>Callbacks run on the link's I/O thread (or at once on the registering thread if the call is
 * already over); UI code must post to the main thread.
 */
public final class LinkCall<T> implements Future<T> {

    /** Receives the outcome of a call. */
    public interface Callback<T> {
        void onResult(T value);

        /** The call threw. Defaults to nothing. */
        default void onFailure(Throwable error) {
        }

        /** The call was cancelled. Defaults to nothing. */
        default void onCancelled() {
        }
    }

    interface Body<T> {
        T run() throws Exception;
    }

    private enum Phase { QUEUED, RUNNING, DONE, CANCELLED }

    private final Body<T> body;
    private final String name;
    private Phase phase = Phase.QUEUED;
    private boolean cancelRequested;
    private Thread runner;
    private T value;
    private Throwable failure;
    private final List<Callback<T>> callbacks = new ArrayList<>();

    LinkCall(String name, Body<T> body) {
        this.name = name;
        this.body = body;
    }

    /** A call that is already over, with a value. */
    static <T> LinkCall<T> completed(String name, T value) {
        LinkCall<T> c = new LinkCall<>(name, null);
        c.phase = Phase.DONE;
        c.value = value;
        return c;
    }

    /** Adds a callback; runs it at once if the call is already over. Returns this call. */
    public LinkCall<T> whenDone(Callback<T> callback) {
        synchronized (this) {
            if (phase == Phase.QUEUED || phase == Phase.RUNNING) {
                callbacks.add(callback);
                return this;
            }
        }
        deliver(callback);
        return this;
    }

    /** Runs the body on the calling (I/O) thread, unless cancelled before it started. */
    void execute() {
        synchronized (this) {
            if (phase != Phase.QUEUED) {
                return;
            }
            phase = Phase.RUNNING;
            runner = Thread.currentThread();
        }
        T v = null;
        Throwable err = null;
        try {
            v = body.run();
        } catch (Throwable t) {
            err = t;
        }
        List<Callback<T>> toCall;
        synchronized (this) {
            runner = null;
            if (cancelRequested) {
                phase = Phase.CANCELLED;
            } else {
                phase = Phase.DONE;
                value = v;
                failure = err;
            }
            toCall = new ArrayList<>(callbacks);
            callbacks.clear();
            notifyAll();
        }
        // An interrupt from cancel() must not reach the next call on this thread.
        Thread.interrupted();
        for (Callback<T> c : toCall) {
            deliver(c);
        }
    }

    private void deliver(Callback<T> c) {
        Phase p;
        T v;
        Throwable err;
        synchronized (this) {
            p = phase;
            v = value;
            err = failure;
        }
        try {
            if (p == Phase.CANCELLED) {
                c.onCancelled();
            } else if (err != null) {
                c.onFailure(err);
            } else {
                c.onResult(v);
            }
        } catch (RuntimeException e) {
            // A failing callback must not stop the I/O thread.
        }
    }

    synchronized boolean isQueued() {
        return phase == Phase.QUEUED;
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        List<Callback<T>> toCall = null;
        synchronized (this) {
            switch (phase) {
                case QUEUED:
                    phase = Phase.CANCELLED;
                    toCall = new ArrayList<>(callbacks);
                    callbacks.clear();
                    notifyAll();
                    break;
                case RUNNING:
                    cancelRequested = true;
                    if (mayInterruptIfRunning && runner != null) {
                        runner.interrupt();
                    }
                    notifyAll(); // waiters in get() throw CancellationException now
                    break;
                default:
                    return false;
            }
        }
        if (toCall != null) {
            for (Callback<T> c : toCall) {
                deliver(c);
            }
        }
        return true;
    }

    @Override
    public synchronized boolean isCancelled() {
        return phase == Phase.CANCELLED || (phase == Phase.RUNNING && cancelRequested);
    }

    @Override
    public synchronized boolean isDone() {
        return phase == Phase.DONE || phase == Phase.CANCELLED || cancelRequested;
    }

    @Override
    public synchronized T get() throws InterruptedException, ExecutionException {
        while (phase == Phase.QUEUED || phase == Phase.RUNNING) {
            if (cancelRequested) {
                throw new CancellationException(name);
            }
            wait();
        }
        return outcome();
    }

    @Override
    public synchronized T get(long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        while (phase == Phase.QUEUED || phase == Phase.RUNNING) {
            if (cancelRequested) {
                throw new CancellationException(name);
            }
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                throw new TimeoutException(name);
            }
            TimeUnit.NANOSECONDS.timedWait(this, left);
        }
        return outcome();
    }

    private T outcome() throws ExecutionException {
        if (phase == Phase.CANCELLED) {
            throw new CancellationException(name);
        }
        if (failure != null) {
            throw new ExecutionException(failure);
        }
        return value;
    }

    @Override
    public synchronized String toString() {
        return name + " " + phase;
    }
}
