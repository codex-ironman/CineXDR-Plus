package dev.akash.cs3engine.java8;

import java.util.Collection;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.SortedSet;

/**
 * A PriorityQueue that can be made with only a Comparator, as Android can from 7.0 (API 24). On older Android
 * {@code OldJava} has an extension make these where it makes a PriorityQueue: every constructor is here.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
public class PriorityQueue8 extends PriorityQueue {
    public PriorityQueue8() { super(); }
    public PriorityQueue8(int capacity) { super(capacity); }
    public PriorityQueue8(Comparator comparator) { super(11, comparator); }
    public PriorityQueue8(int capacity, Comparator comparator) { super(capacity, comparator); }
    public PriorityQueue8(Collection c) { super(c); }
    public PriorityQueue8(PriorityQueue c) { super(c); }
    public PriorityQueue8(SortedSet c) { super(c); }
}
