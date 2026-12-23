package ecgberht.Util;

import java.util.Arrays;

/** Min-heap of indexes without objects. It returns ties in the same order as {@link java.util.PriorityQueue}. */
public class IndexHeap {

    private int[] indexes = new int[1024];
    private double[] keys = new double[1024];
    private int size = 0;

    public void clear() {
        size = 0;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public void add(int index, double key) {
        if (size == keys.length) {
            indexes = Arrays.copyOf(indexes, size * 2);
            keys = Arrays.copyOf(keys, size * 2);
        }
        int slot = size++;
        while (slot > 0) {
            int parent = (slot - 1) >>> 1;
            if (key >= keys[parent]) break;
            set(slot, indexes[parent], keys[parent]);
            slot = parent;
        }
        set(slot, index, key);
    }

    /** Removes the index with the smallest key. The heap must not be empty. */
    public int poll() {
        int result = indexes[0];
        size--;
        int index = indexes[size];
        double key = keys[size];
        int slot = 0;
        while (slot < size >>> 1) {
            int child = 2 * slot + 1;
            if (child + 1 < size && keys[child] > keys[child + 1]) child++;
            if (key <= keys[child]) break;
            set(slot, indexes[child], keys[child]);
            slot = child;
        }
        set(slot, index, key);
        return result;
    }

    private void set(int slot, int index, double key) {
        indexes[slot] = index;
        keys[slot] = key;
    }
}
