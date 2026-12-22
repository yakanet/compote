package demo.tools;

import com.google.common.collect.ImmutableSortedMap;
import java.util.List;

/** {@code compote run -- <command> <arguments>}; without a command, lists them. */
public class Main {

    public static void main(String[] args) {
        var commands = commands();
        if (args.length == 0 || !commands.containsKey(args[0])) {
            System.out.println("commands: " + String.join(", ", commands.keySet()));
            return;
        }
        System.out.println(commands.get(args[0]).run(List.of(args).subList(1, args.length)));
    }

    /** Every {@code @Indexed} command, from the index Compote generated while compiling. */
    private static ImmutableSortedMap<String, Command> commands() {
        var commands = ImmutableSortedMap.<String, Command>naturalOrder();
        for (var type : IndexedClasses.classes()) {
            try {
                var command = (Command) type.getConstructor().newInstance();
                commands.put(command.name(), command);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("cannot create " + type, e);
            }
        }
        return commands.build();
    }
}
