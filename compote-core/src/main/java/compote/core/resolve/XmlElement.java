package compote.core.resolve;

import java.util.List;

/**
 * An XML element with its text, children and line; enough to read a POM and point at the
 * line of any value in it.
 *
 * @param text the element's own text, stripped; empty when it has none
 */
record XmlElement(String name, String text, int line, List<XmlElement> children) {

    XmlElement {
        children = List.copyOf(children);
    }

    /** The first child with that name, or {@code null}. */
    XmlElement child(String childName) {
        for (XmlElement child : children) {
            if (child.name.equals(childName)) {
                return child;
            }
        }
        return null;
    }

    List<XmlElement> children(String childName) {
        return children.stream().filter(child -> child.name.equals(childName)).toList();
    }

    /** The text of the first child with that name, or {@code null} when there is no such child or it is empty. */
    String childText(String childName) {
        XmlElement child = child(childName);
        if (child == null || child.text.isEmpty()) {
            return null;
        }
        return child.text;
    }

    /** The children of the first child with that name, or nothing. */
    List<XmlElement> grandChildren(String childName, String grandChildName) {
        XmlElement child = child(childName);
        if (child == null) {
            return List.of();
        }
        return child.children(grandChildName);
    }
}
