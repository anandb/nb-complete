package github.anandb.netbeans.json;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.ArrayList;
import java.util.List;

public final class TypedArrayBuilder<Item extends Json> implements Json {
    private final List<Item> elements;

    TypedArrayBuilder() {
        this.elements = new ArrayList<>();
    }

    public TypedArrayBuilder<Item> add(Item item) {
        elements.add(item);
        return this;
    }

    public TypedArrayBuilder<Item> addAll(Iterable<? extends Item> items) {
        for (var item : items) {
            elements.add(item);
        }
        return this;
    }

    @JsonValue
    public List<Item> elements() {
        return List.copyOf(elements);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        TypedArrayBuilder<?> that = (TypedArrayBuilder<?>) o;
        return elements.equals(that.elements);
    }

    @Override
    public int hashCode() {
        return elements.hashCode();
    }

    @Override
    public String toString() {
        return elements.toString();
    }
}
