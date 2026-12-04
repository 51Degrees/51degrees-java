/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2026 51 Degrees Mobile Experts Limited, Davidson House,
 * Forbury Square, Reading, Berkshire, United Kingdom RG1 3EU.
 *
 * This Original Work is licensed under the European Union Public Licence
 * (EUPL) v.1.2 and is subject to its terms as set out below.
 *
 * If a copy of the EUPL was not distributed with this file, You can obtain
 * one at https://opensource.org/licenses/EUPL-1.2.
 *
 * The 'Compatible Licences' set out in the Appendix to the EUPL (as may be
 * amended by the European Commission) shall be deemed incompatible for
 * the purposes of the Work and the provisions of the compatibility
 * clause in Article 5 of the EUPL shall not apply.
 *
 * If using the Work as, or as part of, a network application, by
 * including the attribution notice(s) required under Article 5 of the EUPL
 * in the end user terms of the application under an appropriate heading,
 * such notice(s) shall fulfill the requirements of that article.
 * ********************************************************************* */

package fiftyone.pipeline.core.typed;

import fiftyone.pipeline.core.data.TryGetResult;
import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * A key takes any class as its type, so that the class of a generic type,
 * the class of an implementation of the key's type and a class given as a
 * wildcard can all be given, and a value is read back through the key. A
 * map removes a value of another class through such a key and returns it,
 * and puts a value through it in place of one of another class, as do the
 * interface's default putIfAbsent and two threads doing it at once.
 */
public class TypedKeyDefaultTests {

    /** Rounds of two threads replacing one value at the same moment. */
    private static final int ConcurrentRounds = 10000;

    /** The longest a round waits for its two threads. */
    private static final int ConcurrentWaitSeconds = 10;

    private interface Animal {
    }

    /** An animal that counts how often it is closed. */
    private static class Closes implements Animal, AutoCloseable {
        final AtomicInteger closes = new AtomicInteger();

        @Override
        public void close() {
            closes.incrementAndGet();
        }
    }

    private static class Dog extends Closes {
    }

    private static class Cat extends Closes {
    }

    /**
     * A map that leaves putIfAbsent to the interface's default, and passes
     * everything else to a map from the builder.
     */
    private static class DefaultPutIfAbsentMap implements TypedKeyMap {
        private final TypedKeyMap map = new TypedKeyMapBuilder(false).build();

        @Override
        public <T> T get(TypedKey<T> typedKey) {
            return map.get(typedKey);
        }

        @Override
        public <T> T get(Class<T> type) {
            return map.get(type);
        }

        @Override
        public <T> TryGetResult<T> tryGet(TypedKey<T> key) {
            return map.tryGet(key);
        }

        @Override
        public <T> void put(TypedKey<T> typedKey, T value) {
            map.put(typedKey, value);
        }

        @Override
        public <T> T removeIfExists(TypedKey<T> typedKey) {
            return map.removeIfExists(typedKey);
        }

        @Override
        public boolean containsKey(String key) {
            return map.containsKey(key);
        }

        @Override
        public <T> boolean containsKey(TypedKey<T> typedKey) {
            return map.containsKey(typedKey);
        }

        @Override
        public Map<String, Object> asStringKeyMap() {
            return map.asStringKeyMap();
        }

        @Override
        public void close() {
            map.close();
        }

        @Override
        public List<String> getKeys() {
            return map.getKeys();
        }

        @Override
        public int size() {
            return map.size();
        }
    }

    private static TypedKeyMap[] maps() {
        return new TypedKeyMap[]{
            new TypedKeyMapBuilder(false).build(),
            new TypedKeyMapBuilder(true).build(),
            new DefaultPutIfAbsentMap()
        };
    }

    @Test
    public void constructor_ClassOfAGenericType_ReadsTheValue() {
        TypedKeyMap map = new TypedKeyMapBuilder(false).build();
        TypedKey<List<String>> key =
            new TypedKeyDefault<List<String>>("list", List.class);
        map.put(key, Collections.singletonList("value"));

        assertEquals("value", map.get(key).get(0));
    }

    @Test
    public void constructor_DiamondWithClassOfAGenericType_ReadsTheValue() {
        TypedKeyMap map = new TypedKeyMapBuilder(false).build();
        TypedKey<Map<String, String>> key =
            new TypedKeyDefault<>("map", Map.class);
        map.put(key, Collections.singletonMap("name", "value"));

        assertEquals("value", map.get(key).get("name"));
    }

    @Test
    public void constructor_ClassOfAnImplementation_ReadsTheValue() {
        TypedKeyMap map = new TypedKeyMapBuilder(false).build();
        TypedKey<Animal> key = new TypedKeyDefault<Animal>("animal", Dog.class);
        Dog dog = new Dog();
        map.put(key, dog);

        assertSame(dog, map.get(key));
    }

    @Test
    public void constructor_ClassAsAWildcard_GivesThatClass() {
        Class<? extends CharSequence> type = String.class;
        TypedKey<CharSequence> key =
            new TypedKeyDefault<CharSequence>("text", type);

        assertEquals(String.class, key.getType());
    }

    @Test
    public void constructor_TypeFromTheTarget_GivesTheClass() {
        TypedKey<String> key = new TypedKeyDefault<>("key", String.class);

        assertEquals(String.class, key.getType());
    }

    @Test
    public void removeIfExists_ValueOfAnotherClass_RemovesAndReturnsIt() {
        for (TypedKeyMap map : maps()) {
            Cat cat = new Cat();
            map.put(new TypedKeyDefault<>("animal", Cat.class), cat);
            TypedKey<Animal> key =
                new TypedKeyDefault<Animal>("animal", Dog.class);

            assertSame(cat, map.removeIfExists(key));
            assertFalse(map.containsKey("animal"));
        }
    }

    @Test
    public void putIfAbsent_ValueOfAnotherClass_ReplacesIt() {
        for (TypedKeyMap map : maps()) {
            map.put(new TypedKeyDefault<>("animal", Cat.class), new Cat());
            TypedKey<Animal> key =
                new TypedKeyDefault<Animal>("animal", Dog.class);
            Dog dog = new Dog();

            assertSame(dog, map.putIfAbsent(key, dog));
            assertSame(dog, map.get(key));
        }
    }

    @Test
    public void putIfAbsent_ValueOfTheKeyClass_KeepsIt() {
        for (TypedKeyMap map : maps()) {
            TypedKey<Animal> key =
                new TypedKeyDefault<Animal>("animal", Dog.class);
            Dog first = new Dog();
            map.put(key, first);

            assertSame(first, map.putIfAbsent(key, new Dog()));
            assertSame(first, map.get(key));
        }
    }

    @Test
    public void putIfAbsent_NameNotHeld_AddsTheValue() {
        for (TypedKeyMap map : maps()) {
            TypedKey<Animal> key =
                new TypedKeyDefault<Animal>("animal", Dog.class);
            Dog dog = new Dog();

            assertSame(dog, map.putIfAbsent(key, dog));
            assertSame(dog, map.get(key));
        }
    }

    @Test
    public void putIfAbsent_NullHeld_KeepsIt() {
        for (TypedKeyMap map : maps()) {
            map.put(new TypedKeyDefault<>("animal", Cat.class), null);
            TypedKey<Animal> key =
                new TypedKeyDefault<Animal>("animal", Dog.class);

            assertNull(map.putIfAbsent(key, new Dog()));
            assertNull(map.get(key));
        }
    }

    @Test
    public void putIfAbsent_TwoThreadsReplacingAValueOfAnotherClass_GetOneValue()
            throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < ConcurrentRounds; round++) {
                TypedKeyMap map = new TypedKeyMapBuilder(true).build();
                Cat cat = new Cat();
                map.put(new TypedKeyDefault<>("animal", Cat.class), cat);
                TypedKey<Animal> key =
                    new TypedKeyDefault<Animal>("animal", Dog.class);
                CyclicBarrier start = new CyclicBarrier(2);
                Callable<Animal> replace = () -> {
                    start.await();
                    return map.putIfAbsent(key, new Dog());
                };
                Future<Animal> first = threads.submit(replace);
                Future<Animal> second = threads.submit(replace);
                Animal one = first.get(ConcurrentWaitSeconds, TimeUnit.SECONDS);
                Animal other =
                    second.get(ConcurrentWaitSeconds, TimeUnit.SECONDS);

                assertSame("Round " + round, one, other);
                assertSame("Round " + round, one, map.get(key));
                assertEquals("Round " + round, 0, ((Dog) one).closes.get());
                assertEquals("Round " + round, 1, cat.closes.get());
            }
        } finally {
            threads.shutdownNow();
        }
    }
}
