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

import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;

/**
 * A key takes any class as its type, so that the class of a generic type,
 * the class of an implementation of the key's type and a class given as a
 * wildcard can all be given, and a value is read back through the key. A
 * map removes a value of another class through such a key and returns it,
 * and puts a value through it in place of one of another class.
 */
public class TypedKeyDefaultTests {

    private interface Animal {
    }

    private static class Dog implements Animal {
    }

    private static class Cat implements Animal {
    }

    private static TypedKeyMap[] maps() {
        return new TypedKeyMap[]{
            new TypedKeyMapBuilder(false).build(),
            new TypedKeyMapBuilder(true).build()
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
}
