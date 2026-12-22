package compote.intellij;

import com.intellij.openapi.util.IconLoader;
import javax.swing.Icon;

/** Compote's icons: one gray as the platform's own, IntelliJ picking the {@code _dark} variant. */
public interface CompoteIcons {

    Icon COMPOTE = IconLoader.getIcon("/icons/compote.svg", CompoteIcons.class);
}
