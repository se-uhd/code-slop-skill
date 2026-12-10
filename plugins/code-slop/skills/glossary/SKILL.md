---
name: glossary
description: Build or maintain GLOSSARY.md for a code repository and check its terminology. Use when the user asks for a glossary of a code base, for proposed definitions, for the terms that the repository uses without a definition, for a check of competing names or of the vocabulary to avoid, or for a check that the comments, the Markdown documents, the messages of the program, and the identifiers use one term for each concept. Reads the text through the language adapters and lexers of code-slop with `code-slop glossary`, and writes definitions in the form of ISO 704 and in the format of the glossary of ai-slop. Flags competing names, avoided terms, new terms without a definition, and deficient definitions. Writes the glossary and `build/code-slop/glossary-report.md`, converts an existing glossary to the format with --convert, and validates it with --check.
license: MIT
metadata:
  version: "2026-12_rev4"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Glossary of a repository

This skill establishes the concepts of a code repository, records one term for each concept in `GLOSSARY.md`, and
checks how the comments, the documents, the messages, and the identifiers name them. It follows the method of the
repository glossary of ai-slop. The glossary is project content that its authors maintain, and the report records
suggestions for revising the files. Preserve the distinctions that matter to the project and the prose that explains
them.

## Client and paths

The skill works in Claude Code, Codex, and pi. `<skill-dir>` is the directory of this `SKILL.md`. The catalog is in the
first of `<skill-dir>/../../code-slop/catalog/` (the shared copy that `code-slop vendor` wrote) and `<skill-dir>/../../`
(the plugin) that contains `rules/ai-slop/glossary-format.md`.

- `rules/ai-slop/glossary-format.md` defines the format of the glossary and the deficient definitions after ISO 704.
  Where it names the scripts of ai-slop, use the commands below instead.
- `rules/ai-slop/general.md` holds the terminology rules: `G.one-term`, `G.define-once`, `G.distinct-synonyms`,
  `G.definition-form`, `G.no-coinages`, and `G.context-first`. With `--ste`, also read `rules/ai-slop/ste.md`, whose
  `T.one-meaning` applies.

The command line is `code-slop`. Run it as `java -jar "$JAR" <command>`, where `$JAR` is the file in `$CODE_SLOP_JAR`,
or the `code-slop-cli-*.jar` in it when it is a directory, or else the `code-slop-cli-*.jar` in the directory that
`mise where http:code-slop-cli` prints. Without a jar, tell the user, and read the files with `git grep` instead of the
commands.

- `glossary` prints a table of terms: the terms of the glossary and the compounds of the identifiers, such as
  `exemption comment` for `ExemptionComment`. Each row has the uses in prose, the identifiers, the files, the status in
  the glossary, and the first use. A compound needs `--min-uses <n>` uses in prose (default 2).
- `glossary --check` checks the repository against the glossary. It fails on an avoided word that is also a term and
  on a use of a word that a row avoids in every sense. It prints these candidates:
  - the uses of a word avoided in one sense;
  - the identifiers that contain an avoided word;
  - the phrases that share the head noun of a term;
  - the compounds without an entry;
  - the definitions that a pattern marks as deficient.
- Both read the comments of every language that code-slop reads, the Markdown files, the string literals with prose of
  the files outside the tests, and the identifiers. `--exclude <glob>,<glob>` and `[glossary] exclude` keep files out,
  and `--glossary <file>` names another glossary.

## Inputs and outputs

- No argument: build or update the glossary of the repository at the working directory, and check the repository.
- `--check`: read the existing glossary and write only the report. Without a glossary, explain that a normal run
  creates it, and stop.
- `--convert`: rewrite the existing glossary into the format and its definitions into the form of ISO 704 before the
  check, as the section on existing glossaries of `rules/ai-slop/glossary-format.md` describes.
- `--exclude=<glob>` (repeatable): skip records and data, such as `docs/adr/*`.
- `--ste`: write the definitions and notes in Simplified Technical English (STE), and apply `T.one-meaning` to the key
  words.

The skill writes the glossary (not in check mode), and `build/code-slop/glossary-report.md` with the `.gitignore` of
its folder (step 6). It must not edit the other files of the repository.

## Workflow

1. **Read the text.** Run `java -jar "$JAR" glossary` and save the table in a scratch directory outside the
   repository. List the directories of the repository with `git ls-files | sed 's|/[^/]*$||' | sort | uniq -c`, and
   sort them into the kinds of the method of ai-slop. Defining sources state what the terms mean: the README,
   `AGENTS.md`, `CLAUDE.md`, design documents, current decision records, and the doc comments of the main modules.
   Using sources use the terms: other documents, comments, messages, scripts, and tests. Records keep the terms of
   their date: the changelog, dated notes, decision records that describe a past state, and commit messages. Data is
   text that the project stores but did not write, such as fixtures and copies of other projects. Exclude the records
   and the data with `--exclude` in every later run, and name them in the scope paragraph.

2. **Establish the concepts.** Read the defining sources in full where they describe the product and its terms, and
   the using sources through searches for the terms of the table and their variants. Identify the concepts that
   readers have to tell apart: the parts of the system, roles, data, states, commands, and named artifacts. For each,
   collect its terms and paraphrases with their locations, the passages that define it, and the identifiers that name
   it, which the table lists by compound. Compare meanings before grouping names: two modules can use one word for two
   concepts. Record a distinction that the sources leave unclear as an open question.

3. **Write or update the glossary.** Skip this step in check mode. Prefer an established term of the glossary, then an
   explicit definition of a defining source, then the wording that users see in the messages, then the most frequent
   term. Do not invent a label to replace several existing ones. Write the glossary in the format of
   `rules/ai-slop/glossary-format.md`, with the Code column. Write each definition in the form of `G.definition-form`:
   the superordinate concept without an article, the delimiting characteristics, and notes for the rest. Apply the
   substitution test to each definition. Mark a definition as proposed unless a defining source states it. In an
   existing glossary, keep its structure, its definitions, and the edits of its authors, unless `--convert` is passed.

4. **Vocabulary to avoid.** Put the competing names that the sources replace into the table of vocabulary to avoid, with
   the sense in which each is avoided. A row whose scope starts with `Retired`, the word of ai-slop for retired
   vocabulary, avoids its words in every sense. The `code-slop.toml` of a repository can name the glossary in
   `[vocabulary] glossary`. Then the checks of code-slop fail on every use of such a word:
   `no-avoided-words-in-comments` in comments, `no-avoided-words-in-markdown` in Markdown files, and
   `no-avoided-words-in-messages` in commit messages and messages. `[vocabulary] glossary-scope` sets another pattern
   for such rows. Every other row avoids a word in one sense, which only a review judges. A term of the glossary must
   never be vocabulary to avoid. `no-avoided-words-in-markdown` leaves the words of the table to the glossary itself, so
   its notes can name the old terms. A word of `[vocabulary.avoid]` that the table does not list needs
   `<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` on the line above the table.

5. **Check.** Run `java -jar "$JAR" glossary --check` with the exclusions of step 1. A violation is a defect unless you
   show that the row is wrong, which must go into the report as a revision of the row. Judge each candidate:
   - a use of a word avoided in one sense: report the uses in the avoided sense;
   - an identifier with an avoided word: list it under author judgment with the files that declare it, since a rename
     is a refactoring;
   - a phrase that shares the head noun of a term: quote the passage that establishes the term and the passage with
     the phrase, and report the phrase when both name the same thing;
   - a compound without an entry: add it to the glossary when readers have to tell it apart, or leave it when it is an
     ordinary phrase;
   - a deficient definition: rewrite it in the form of the format, and name the clause of ISO 704 that
     `rules/ai-slop/glossary-format.md` gives for the defect.
   When a word shows up in the avoided sense in more than about 20 places, report a few as findings and put the count
   and the files under author judgment.

6. **Report.** Write `build/code-slop/glossary-report.md` below the root, or write it to a path that the user names.
   Before you write, create the folder of the reports at the root, with a `.gitignore` that ignores every file in the
   folder:

   ```sh
   mkdir -p build/code-slop && printf '*\n' >build/code-slop/.gitignore
   ```

   Git then ignores the report also in a repository that does not ignore `build/`, so that no check of the repository
   reads it. Do not commit the report. The report must have these sections:
   - the scope: the repository, the commit, the glossary, the excluded records and data, and the version of code-slop;
   - the findings, grouped by file, each with the rule ID, the location, a verbatim quote, the suggested revision, and
     the reason;
   - the defects of the glossary;
   - the items requiring author judgment, with each proposed definition written in full.
   State it in the report when the review found no confirmed issue.

7. **Answer.** Tell the user the paths of the glossary and the report, the main decisions on terms, and the open
   questions. Stop without committing or changing other files.
