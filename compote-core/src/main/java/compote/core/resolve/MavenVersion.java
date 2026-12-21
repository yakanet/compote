package compote.core.resolve;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A version ordered like Maven orders versions: {@code 1.0-alpha-1 < 1.0-beta < 1.0-rc1
 * < 1.0-SNAPSHOT < 1.0 = 1.0.0 = 1.0-ga < 1.0-sp < 1.0.1}, numbers compared as numbers.
 *
 * <p>A version is split into items at {@code .}, {@code -} and at every switch between digits
 * and letters; a {@code -} or a switch starts a nested list. Trailing zeros and release
 * qualifiers are dropped from each list, so that {@code 1.0} equals {@code 1}.
 */
public final class MavenVersion implements Comparable<MavenVersion> {

    private static final List<String> QUALIFIERS = List.of("alpha", "beta", "milestone", "rc", "snapshot", "", "sp");
    private static final Map<String, String> ALIASES = Map.of("ga", "", "final", "", "release", "", "cr", "rc");
    private static final String RELEASE = String.valueOf(QUALIFIERS.indexOf(""));

    private final String text;
    private final ListItem items;

    private MavenVersion(String text) {
        this.text = text;
        this.items = parse(text.toLowerCase(Locale.ROOT));
    }

    public static MavenVersion of(String text) {
        return new MavenVersion(text);
    }

    @Override
    public int compareTo(MavenVersion other) {
        return items.compareTo(other.items);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof MavenVersion version && compareTo(version) == 0;
    }

    @Override
    public int hashCode() {
        return items.toString().hashCode();
    }

    @Override
    public String toString() {
        return text;
    }

    private static ListItem parse(String version) {
        ListItem root = new ListItem();
        ListItem list = root;
        Deque<ListItem> stack = new ArrayDeque<>();
        stack.push(list);
        boolean digits = false;
        int start = 0;
        for (int i = 0; i < version.length(); i++) {
            char c = version.charAt(i);
            if (c == '.' || c == '-') {
                list.add(itemOrZero(digits, version.substring(start, i)));
                start = i + 1;
                if (c == '-') {
                    list = nested(list, stack);
                }
            } else if (Character.isDigit(c)) {
                if (!digits && i > start) {
                    list.add(new StringItem(version.substring(start, i), true));
                    start = i;
                    list = nested(list, stack);
                }
                digits = true;
            } else {
                if (digits && i > start) {
                    list.add(item(true, version.substring(start, i)));
                    start = i;
                    list = nested(list, stack);
                }
                digits = false;
            }
        }
        if (version.length() > start) {
            list.add(item(digits, version.substring(start)));
        }
        while (!stack.isEmpty()) {
            stack.pop().normalize();
        }
        return root;
    }

    private static ListItem nested(ListItem parent, Deque<ListItem> stack) {
        ListItem child = new ListItem();
        parent.add(child);
        stack.push(child);
        return child;
    }

    private static Item itemOrZero(boolean digits, String text) {
        if (text.isEmpty()) {
            return new IntItem(BigInteger.ZERO);
        }
        return item(digits, text);
    }

    private static Item item(boolean digits, String text) {
        if (digits) {
            return new IntItem(new BigInteger(text));
        }
        return new StringItem(text, false);
    }

    private sealed interface Item permits IntItem, StringItem, ListItem {

        /** Compares with another item, or with "nothing" when {@code other} is null. */
        int compareTo(Item other);

        boolean isNull();
    }

    private record IntItem(BigInteger value) implements Item {

        @Override
        public int compareTo(Item other) {
            return switch (other) {
                case null -> value.signum();
                case IntItem number -> value.compareTo(number.value);
                case StringItem ignored -> 1;
                case ListItem ignored -> 1;
            };
        }

        @Override
        public boolean isNull() {
            return value.signum() == 0;
        }

        @Override
        public String toString() {
            return value.toString();
        }
    }

    private static final class StringItem implements Item {

        private final String value;

        StringItem(String value, boolean followedByDigit) {
            String expanded = value;
            if (followedByDigit && value.length() == 1) {
                expanded = switch (value.charAt(0)) {
                    case 'a' -> "alpha";
                    case 'b' -> "beta";
                    case 'm' -> "milestone";
                    default -> value;
                };
            }
            this.value = ALIASES.getOrDefault(expanded, expanded);
        }

        /** Known qualifiers sort by their rank; unknown ones after all of them, alphabetically. */
        private static String comparable(String qualifier) {
            int rank = QUALIFIERS.indexOf(qualifier);
            if (rank < 0) {
                return QUALIFIERS.size() + "-" + qualifier;
            }
            return String.valueOf(rank);
        }

        @Override
        public int compareTo(Item other) {
            return switch (other) {
                case null -> comparable(value).compareTo(RELEASE);
                case IntItem ignored -> -1;
                case StringItem text -> comparable(value).compareTo(comparable(text.value));
                case ListItem ignored -> -1;
            };
        }

        @Override
        public boolean isNull() {
            return value.isEmpty();
        }

        @Override
        public String toString() {
            return value;
        }
    }

    private static final class ListItem implements Item {

        private final List<Item> items = new ArrayList<>();

        void add(Item item) {
            items.add(item);
        }

        /** Drops trailing zeros and release qualifiers. */
        void normalize() {
            for (int i = items.size() - 1; i >= 0; i--) {
                Item last = items.get(i);
                if (last.isNull()) {
                    items.remove(i);
                } else if (!(last instanceof ListItem)) {
                    break;
                }
            }
        }

        @Override
        public int compareTo(Item other) {
            return switch (other) {
                case null -> compareToNothing();
                case IntItem ignored -> -1;
                case StringItem ignored -> 1;
                case ListItem list -> compareItems(list);
            };
        }

        private int compareToNothing() {
            if (items.isEmpty()) {
                return 0;
            }
            return items.getFirst().compareTo(null);
        }

        private int compareItems(ListItem other) {
            Iterator<Item> left = items.iterator();
            Iterator<Item> right = other.items.iterator();
            while (left.hasNext() || right.hasNext()) {
                Item l = next(left);
                Item r = next(right);
                int result;
                if (l == null) {
                    result = -r.compareTo(null);
                } else {
                    result = l.compareTo(r);
                }
                if (result != 0) {
                    return result;
                }
            }
            return 0;
        }

        private static Item next(Iterator<Item> iterator) {
            if (iterator.hasNext()) {
                return iterator.next();
            }
            return null;
        }

        @Override
        public boolean isNull() {
            return items.isEmpty();
        }

        @Override
        public String toString() {
            return items.toString();
        }
    }
}
