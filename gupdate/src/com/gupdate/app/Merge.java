package com.gupdate.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure merge planner for 「导入 / 恢复」: for every incoming row it decides whether it is new, byte
 * identical to the local one, or would overwrite a local row with different content.
 *
 * <p>Deliberately free of Android and org.json types so {@code test/run.sh} can cover it: the
 * activity only projects a {@link TrackedItem} into an {@link Entry} and reads the plan back.
 */
final class Merge {

    /** One row as the planner sees it: identity, a human label, and a fingerprint of its content. */
    static final class Entry {
        final String key;
        final String label;
        final String signature;

        Entry(String key, String label, String signature) {
            this.key = key == null ? "" : key;
            this.label = label == null ? "" : label;
            this.signature = signature == null ? "" : signature;
        }
    }

    static final class Plan {
        final List<Entry> added = new ArrayList<>();
        /** Rows that exist locally with a different definition; applying the file overwrites them. */
        final List<Entry> changed = new ArrayList<>();
        int identical;

        boolean hasConflicts() {
            return !changed.isEmpty();
        }

        /** "a、b、c 等 7 条" — capped so a 300-row import does not turn into a wall of text. */
        String conflictNames(int limit) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < changed.size() && i < limit; i++) {
                if (i > 0) sb.append("、");
                sb.append(changed.get(i).label);
            }
            if (changed.size() > limit) {
                sb.append(" 等 ").append(changed.size()).append(" 条");
            }
            return sb.toString();
        }

        String counts() {
            StringBuilder sb = new StringBuilder();
            sb.append("新增 ").append(added.size());
            sb.append(" · 覆盖 ").append(changed.size());
            sb.append(" · 未变 ").append(identical);
            return sb.toString();
        }
    }

    private Merge() {
    }

    /**
     * @param local    the rows currently on the device, in display order
     * @param incoming the rows read from the file, in file order
     */
    static Plan plan(List<Entry> local, List<Entry> incoming) {
        Map<String, Entry> byKey = new LinkedHashMap<>();
        for (Entry entry : local) byKey.put(entry.key, entry);
        Plan plan = new Plan();
        for (Entry entry : incoming) {
            if (entry.key.isEmpty()) continue;
            Entry previous = byKey.get(entry.key);
            if (previous == null) {
                byKey.put(entry.key, entry);
                plan.added.add(entry);
            } else if (!previous.signature.equals(entry.signature)) {
                byKey.put(entry.key, entry);
                plan.changed.add(entry);
            } else {
                plan.identical++;
            }
        }
        return plan;
    }
}