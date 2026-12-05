package khora.query.neo4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import khora.events.Assertion.Literal;
import khora.events.Assertion.Ref;
import khora.events.Assertion.Value;
import khora.events.Identity;
import khora.events.json.Json;
import khora.query.Condition;
import khora.query.Operator;
import khora.query.Query;

/**
 * A {@link Query} as one Cypher query over the graph {@link Neo4jDatastore} keeps, with its
 * parameters.
 *
 * <p>Each column holds a value as a pair {@code [kind, value]}: kind 0 is an integer, 1 a string
 * and 2 a reference, whose value is the identity it names. Pairs compare equal when the values do,
 * and sort as {@code Values.ORDER} does: by kind, then by value. Each operator is a subquery that
 * returns its columns; under {@code set} semantics it returns distinct rows, as the operators'
 * Javadoc says.
 */
final class CypherQuery {
    /** A value's pair, from the node {@code o} at the end of a statement's relationship. */
    private static final String PAIR = "CASE WHEN %1$s:Value THEN [%1$s.kind, %1$s.value] ELSE [2, %1$s.id] END";

    private final Map<String, Object> parameters = new HashMap<>();
    private final Map<String, String> variables = new LinkedHashMap<>();
    private final boolean set;
    private final String text;

    private CypherQuery(Query query) {
        this.set = query.semantics() == Query.Semantics.SET;
        var returns = query.returns().stream().map(this::variable).collect(Collectors.joining(", "));
        var text = new StringBuilder("CALL () {\n").append(operator(query.body())).append("\n}\n");
        text.append(set ? "WITH DISTINCT " : "WITH ").append(returns);
        if (!query.order().isEmpty()) {
            text.append("\nORDER BY ").append(query.order().stream()
                    .map(s -> variable(s.column()) + (s.descending() ? " DESC" : " ASC"))
                    .collect(Collectors.joining(", ")));
        }
        query.page().ifPresent(p -> text.append("\nSKIP ").append(parameter(p.offset()))
                .append(" LIMIT ").append(parameter(p.limit())));
        text.append("\nRETURN ").append(returns);
        this.text = text.toString();
    }

    /** {@code query} in Cypher. */
    static CypherQuery of(Query query) {
        return new CypherQuery(query);
    }

    String text() {
        return text;
    }

    Map<String, Object> parameters() {
        return Map.copyOf(parameters);
    }

    /** The Cypher variable of {@code column}: column names are not Cypher names. */
    String variable(String column) {
        return variables.computeIfAbsent(column, c -> "c" + variables.size());
    }

    private String parameter(Object value) {
        var name = "p" + parameters.size();
        parameters.put(name, value);
        return "$" + name;
    }

    private String returning(List<String> columns) {
        return (set ? "RETURN DISTINCT " : "RETURN ")
                + columns.stream().map(this::variable).collect(Collectors.joining(", "));
    }

    private String operator(Operator op) {
        return switch (op) {
            case Operator.Scan s when s.attribute().isEmpty() ->
                    "MATCH (n_:Entity)\n" + (set ? "RETURN DISTINCT " : "RETURN ") + "[2, n_.id] AS " + variable(s.as());
            case Operator.Scan s -> "MATCH (n_:Thing)-[:$(" + parameter(s.attribute().get().value()) + ")]->(o_)\n"
                    + (set ? "RETURN DISTINCT " : "RETURN ") + "[2, n_.id] AS " + variable(s.as()) + ", "
                    + PAIR.formatted("o_") + " AS " + variable(s.value().get());
            case Operator.Filter f -> "CALL () {\n" + operator(f.input()) + "\n}\nWITH * WHERE " + condition(f.where())
                    + "\n" + returning(f.columns());
            case Operator.Not n -> {
                var minus = n.minus().columns().stream().map(this::variable).collect(Collectors.joining(", "));
                yield "CALL () {\n" + operator(n.minus()) + "\n}\nWITH collect([" + minus + "]) AS minus_\n"
                        + "CALL () {\n" + operator(n.input()) + "\n}\nWITH * WHERE NOT [" + minus + "] IN minus_\n"
                        + returning(n.columns());
            }
            case Operator.Aggregate a -> aggregate(a);
        };
    }

    private String aggregate(Operator.Aggregate a) {
        var keys = new ArrayList<String>();
        a.group().forEach(c -> keys.add(variable(c) + " AS " + variable(c)));
        var of = a.of().map(this::variable).orElse(null);
        var computed = switch (a.function()) {
            case COUNT -> "[0, count(*)]";
            // reduce, not sum: sum turns an overflow into a float, + refuses it.
            case SUM -> "[0, reduce(s_ = 0, x_ IN collect(CASE WHEN " + of + "[0] = 0 THEN " + of + "[1] END) | s_ + x_)]";
            case MIN -> "min(" + of + ")";
            case MAX -> "max(" + of + ")";
        };
        keys.add(computed + " AS " + variable(a.as()));
        var text = "CALL () {\n" + operator(a.input()) + "\n}\nWITH " + String.join(", ", keys);
        if (a.function() == Operator.Function.MIN || a.function() == Operator.Function.MAX) {
            // Over no rows and no groups, min and max give null: no row, as the operator says.
            text += " WHERE " + variable(a.as()) + " IS NOT NULL";
        }
        return text + "\n" + returning(a.columns());
    }

    private String condition(Condition c) {
        return switch (c) {
            case Condition.Has h -> {
                var column = variable(h.column());
                var match = "MATCH (:Thing {id: " + column + "[1]})-[:$(" + parameter(h.attribute().value()) + ")]->(h_)";
                var where = h.value().map(v -> " WHERE " + PAIR.formatted("h_") + " = " + parameter(pair(v))).orElse("");
                yield "(" + column + "[0] = 2 AND EXISTS { " + match + where + " })";
            }
            case Condition.Compare k -> compare(variable(k.column()), k.op(), k.value());
            case Condition.And a -> a.all().stream().map(this::condition).collect(Collectors.joining(" AND ", "(", ")"));
            case Condition.Or o -> o.any().stream().map(this::condition).collect(Collectors.joining(" OR ", "(", ")"));
        };
    }

    /** As {@code Values.compare}: {@code eq} and {@code ne} on any values, the others within integers or strings. */
    private String compare(String column, Condition.Op op, Value value) {
        var pair = pair(value);
        return switch (op) {
            case EQ -> column + " = " + parameter(pair);
            case NE -> column + " <> " + parameter(pair);
            case LT, LE, GT, GE -> {
                if (value instanceof Ref) {
                    yield "false";
                }
                var symbol = switch (op) {
                    case LT -> "<";
                    case LE -> "<=";
                    case GT -> ">";
                    default -> ">=";
                };
                yield "(" + column + "[0] = " + pair.get(0) + " AND " + column + "[1] " + symbol + " "
                        + parameter(pair.get(1)) + ")";
            }
        };
    }

    /** The pair a value is kept as in a column. */
    static List<Object> pair(Value value) {
        return switch (value) {
            case Literal(Json.Int n) -> List.of(0L, n.value());
            case Literal(Json.Str s) -> List.of(1L, s.value());
            case Literal l -> throw new IllegalStateException("a literal is a string or an integer");
            case Ref r -> List.of(2L, r.id().value());
        };
    }

    /** The value of a pair read back from Neo4j. */
    static Value value(List<Object> pair) {
        long kind = (Long) pair.get(0);
        return switch ((int) kind) {
            case 0 -> new Literal(new Json.Int((Long) pair.get(1)));
            case 1 -> new Literal(new Json.Str((String) pair.get(1)));
            case 2 -> new Ref(new Identity((String) pair.get(1)));
            default -> throw new IllegalStateException("no kind of value " + kind);
        };
    }
}
