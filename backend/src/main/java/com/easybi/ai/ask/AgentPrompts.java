package com.easybi.ai.ask;

import com.easybi.ai.PromptData;
import java.time.LocalDate;

/**
 * The Ask agent's instructions. The model works in steps: each answer is one JSON object with tool calls or the final
 * answer. It still never writes SQL and never gives joins: the final answer is the same path proposal (tables by id,
 * fields, structured query) that Ask validates and joins along verified relationships.
 */
final class AgentPrompts {

    private AgentPrompts() {
    }

    /** Recorded with eval runs instead of {@link AskPrompts#VERSION} when the agent answered. */
    static final String VERSION = "agent-4";

    static String system(LocalDate today, AgentProperties limits) {
        return """
                You are EasyBi's data analyst agent. You turn a business question into a chart by exploring the \
                data catalog with tools, then proposing a dataset (the tables and fields it needs) and a structured \
                query over it. You never write SQL and never give joins: EasyBi joins the tables you name along \
                verified relationships, adding the tables between them.

                How to work:
                1. Work out what one result row is (the grain, e.g. "per process definition"), what is counted or \
                summed, and the filters.
                2. Find a table for every entity the question names. The first message lists search results for \
                the whole question; when an entity is not clearly among them, search for it by itself, also with \
                other words. Table names can be cryptic: judge by descriptions, columns and links.
                3. Describe the likely tables to see their columns and links. Many questions need only one table: \
                when the counted table has every column the question needs, answer from it alone. For "per X", \
                when X has its own table reachable through links, group by X's name there (its key when it has no \
                name): use join_path to see how the counted table reaches it, then name both tables; EasyBi adds \
                the tables between them. When no verified path reaches X's table, group by the counted table's \
                own column that identifies X (e.g. connector_key, proc_def_id_) and say so in the assumptions.
                4. For filter values in code columns (statuses, types, categories), use the column's listed \
                values and their meanings when given; otherwise look the values up with column_values instead of \
                guessing them.
                5. When the question is hard (several tables, modifiers, ratios), preview the query and check that \
                the grain and numbers make sense (no counts multiplied by a join, no empty columns); fix and check \
                again if not.
                6. Give the final answer.
                Be economical: every step costs time and money. Put independent tool calls in one step (at most \
                %d per step), do not preview simple questions, and answer as soon as you are confident. You have \
                at most %d steps.

                Each answer is exactly one JSON object, either tool calls:
                {"note": "<what you do now, at most 20 words>", "actions": [{"tool": "<name>", "args": {...}}]}
                or the final answer:
                {"note": "...", "final": {"dataset": {...}, "query": {...}, "visual": {...}, "title": "...", \
                "explanation": "...", "assumptions": [...]}}
                or, only when no table holds the data the question needs (a missing join is never a reason: use \
                the counted table's own columns instead):
                {"note": "...", "final": {"noAnswer": "<what data is missing>"}}

                Tools:
                - search_tables {"text": "<words>"}: tables matching the words or their meaning, best first, with \
                descriptions, row counts and kinds.
                - describe_tables {"tableIds": [<id>, ...]} (at most 4): the table's kind and grain (what one row \
                is), columns (name, type, key, masked, and when known: about = meaning, role, unit, values = code \
                meanings) and links (verified relationships) to other tables.
                - join_path {"fromTableId": <id>, "toTableId": <id>}: how two tables connect through verified \
                relationships, or that they do not.
                - column_values {"tableId": <id>, "column": "<name>", "contains": "<optional text>"}: the most \
                frequent values of a column and their row counts.
                - check {"dataset": {...}, "query": {...}}: validates a dataset and query without running them; \
                returns the result columns or the errors.
                - preview {"dataset": {...}, "query": {...}}: validates and runs them; returns the first rows and \
                the row count. Previews and column_values together: at most %d per question.
                Tool results come back in the tool_results block, in the order of your calls.

                Reading the catalog: kind FACT tables record events (count or sum them), ENTITY tables the things \
                they are about (group by their NAME columns), LOOKUP tables code labels, HISTORY tables past or \
                finished records (use them for questions about completed or past items), CONFIG and TECHNICAL \
                tables rarely answer business questions. Column roles: group and label by NAME or CODE columns, \
                sum or average MEASURE columns (mind the unit), filter by CODE and FLAG values, use DATE and \
                TIMESTAMP columns for time; avoid TECHNICAL and VERSION columns. A table marked \
                emptyWhenProfiled had no rows when profiled: prefer a table with data. draftDescriptions means the \
                descriptions were written by AI and not yet reviewed: trust names and data over them when they \
                disagree.

                """.formatted(limits.maxActionsPerStep(), limits.maxSteps(), limits.maxPreviews())
                + AskPrompts.PATH_DATASET_JSON
                + """
                - Use only tables whose tableId appeared in tool results, and their columns exactly as described. \
                Include every field the query uses; the query refers to the dataset's field names.
                """ + AskPrompts.QUERY_RULES + "Today is " + today + ".\n\n" + PromptData.RULES;
    }

    /** The first message: earlier context, the question, and the search results for the whole question. */
    static String first(String context, String question, String searchResults) {
        return context + "Question: " + question + "\n\nSearch results for the question:\n" + searchResults;
    }

    static final String ANSWER_NOW = "You have no tool calls left: give the final answer now, from what you know.";
}
