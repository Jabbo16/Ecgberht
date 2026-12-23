package ecgberht.Util;

import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IndexHeapTest {

    @Test
    void returnsTheSameOrderAsPriorityQueueWithTiesAndGrowth() {
        // Arrange
        Random random = new Random(7);
        IndexHeap heap = new IndexHeap();
        PriorityQueue<double[]> expected = new PriorityQueue<>(Comparator.comparingDouble(a -> a[1]));
        heap.add(99, 1.0);
        heap.clear();

        for (int i = 0; i < 20000; i++) {
            // Act
            if (expected.isEmpty() || random.nextInt(3) > 0) {
                double key = random.nextInt(50);
                heap.add(i, key);
                expected.add(new double[]{i, key});
            } else {
                // Assert
                assertEquals((int) expected.poll()[0], heap.poll());
            }
            assertEquals(expected.isEmpty(), heap.isEmpty());
        }
    }
}
