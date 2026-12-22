package demo.tools;

import java.util.List;

/** A command of the tool; implementations are found by the {@code @Indexed} index, not by scanning. */
public interface Command {

    /** The word that selects the command. */
    String name();

    /** What the command prints for {@code arguments}. */
    String run(List<String> arguments);
}
