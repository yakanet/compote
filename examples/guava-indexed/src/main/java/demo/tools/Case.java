package demo.tools;

import com.google.common.base.CaseFormat;
import compote.indexed.Indexed;
import java.util.List;
import java.util.stream.Collectors;

/** {@code case hello_world} prints {@code helloWorld}, with Guava's {@link CaseFormat}. */
@Indexed
public class Case implements Command {

    @Override
    public String name() {
        return "case";
    }

    @Override
    public String run(List<String> arguments) {
        return arguments.stream()
                .map(word -> CaseFormat.LOWER_UNDERSCORE.to(CaseFormat.LOWER_CAMEL, word))
                .collect(Collectors.joining(" "));
    }
}
