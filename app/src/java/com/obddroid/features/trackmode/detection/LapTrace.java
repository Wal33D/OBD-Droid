package com.obddroid.features.trackmode.detection;

import java.util.ArrayList;
import java.util.List;

/** How far the car had driven at which time: from it, two laps compare at the same distance. */
final class LapTrace {

    private static final class Node {
        final long time;
        final double distance; // meters from the start of the trace

        Node(long time, double distance) {
            this.time = time;
            this.distance = distance;
        }
    }

    // In the order driven: neither time nor distance goes back
    private final List<Node> nodes = new ArrayList<>();

    void add(PathStep step) {
        // The car may have stood still since the last step
        addNode(step.fromTime, length());
        addNode(step.toTime, length() + step.length());
    }

    private void addNode(long time, double distance) {
        if (!nodes.isEmpty()) time = Math.max(time, last().time);
        nodes.add(new Node(time, distance));
    }

    private Node last() {
        return nodes.get(nodes.size() - 1);
    }

    /** Meters driven. */
    double length() {
        return nodes.isEmpty() ? 0 : last().distance;
    }

    /** Ends this trace at the given time and returns what was driven after it, as a new trace. */
    LapTrace splitAt(long time) {
        int cut = nodes.size();
        while (cut > 0 && nodes.get(cut - 1).time > time) cut--;

        LapTrace rest = new LapTrace();
        if (nodes.isEmpty()) return rest;

        List<Node> after = nodes.subList(cut, nodes.size());
        double distance = length();
        if (cut == 0) {
            distance = 0;
        } else if (!after.isEmpty()) {
            Node a = nodes.get(cut - 1);
            Node b = after.get(0);
            distance = a.distance + (b.distance - a.distance) * (time - a.time) / (b.time - a.time);
        }
        rest.nodes.add(new Node(time, 0));
        for (Node node : after) {
            rest.nodes.add(new Node(node.time, node.distance - distance));
        }
        after.clear();
        nodes.add(new Node(time, distance));
        return rest;
    }

    /** Milliseconds from the start of the trace until the car had driven so far; at most all of it. */
    long timeTo(double distance) {
        if (nodes.isEmpty()) return 0;

        int low = 0;
        int high = nodes.size() - 1;
        while (low < high) { // the first node at least so far
            int middle = (low + high) / 2;
            if (nodes.get(middle).distance >= distance) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        long start = nodes.get(0).time;
        Node b = nodes.get(low);
        if (low == 0 || b.distance <= distance) return b.time - start;

        Node a = nodes.get(low - 1);
        double fraction = (distance - a.distance) / (b.distance - a.distance);
        return Math.round(a.time + fraction * (b.time - a.time)) - start;
    }
}
