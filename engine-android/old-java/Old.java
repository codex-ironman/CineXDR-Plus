package oldjava;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;

/**
 * Code as an extension's is: Java 8's calls left as they are (D8 at API 24, without desugaring). OldJavaTest rewrites it
 * for Android 6 and runs it, which must give what it gives as it is. Built by tools/old-java-fixture.sh.
 */
public class Old {
    public static String run() {
        StringBuilder out = new StringBuilder();
        ConcurrentHashMap<String, Integer> counts = new ConcurrentHashMap<>();
        counts.compute("a", (k, v) -> v == null ? 1 : v + 1);
        counts.compute("a", (k, v) -> v == null ? 1 : v + 1);
        counts.computeIfAbsent("b", k -> 7);
        counts.computeIfPresent("b", (k, v) -> v * 2);
        counts.merge("c", 5, Integer::sum);
        counts.merge("c", 5, Integer::sum);
        counts.putIfAbsent("d", 1);
        counts.remove("d", 1);
        out.append(new TreeMap<>(counts)).append('|');
        Set<String> keys = counts.keySet();
        out.append(keys.contains("a")).append('|');
        Set<String> seen = ConcurrentHashMap.newKeySet();
        seen.add("x"); seen.add("y");
        seen.removeIf(s -> s.equals("x"));
        out.append(seen).append('|');
        Map<String, String> m = new LinkedHashMap<>();
        m.put("k", "v");
        out.append(m.getOrDefault("k", "-")).append(m.getOrDefault("z", "-")).append('|');
        m.forEach((k, v) -> out.append(k).append('=').append(v));
        m.replaceAll((k, v) -> v.toUpperCase());
        out.append(m).append('|');
        List<Integer> list = new ArrayList<>(Arrays.asList(3, 1, 2));
        list.sort((a, b) -> b - a);
        list.forEach(i -> out.append(i));
        list.replaceAll(i -> i * 10);
        list.iterator().forEachRemaining(i -> out.append(',').append(i));
        out.append('|');
        PriorityQueue<String> queue = new PriorityQueue<>((a, b) -> b.compareTo(a));
        queue.add("p"); queue.add("z"); queue.add("q");
        out.append(queue.poll()).append('|');
        out.append(Math.floorMod(-7, 3)).append(Integer.hashCode(5)).append(Double.hashCode(1.5)).append(Long.sum(2, 3)).append('|');
        out.append(Base64.getEncoder().encodeToString("StreamLah?".getBytes())).append(' ');
        out.append(new String(Base64.getUrlDecoder().decode("U3RyZWFtTGFoPw"))).append(' ');
        out.append(Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[] {-5, -1})).append('|');
        out.append(String.join("-", "a", "b")).append(Integer.toUnsignedString(-1)).append(Long.divideUnsigned(-1L, 10)).append('|');
        Function<String, Integer> length = String::length;
        Supplier<String> said = () -> "said";
        out.append(length.apply(said.get()));
        return out.toString();
    }
}
