---
name: glossary
description: Build or maintain GLOSSARY.md for a code repository and check its terminology. Use when the user asks for a glossary of a code base, for proposed definitions, for the terms that the repository uses without a definition, for a check of competing names or of the vocabulary to avoid, or for a check that the comments, the Markdown documents, the program messages, and the identifiers use one term for each concept. Reads the text with `code-slop glossary`, which uses the language adapters and lexers of code-slop, and writes definitions in the form of ISO 704 and in the glossary format of ai-slop. Flags competing names, avoided terms, new terms without a definition, and deficient definitions. Writes the glossary and `build/code-slop/glossary-report.md`, converts an existing glossary to the format with --convert, and checks it with --check.
license: MIT
metadata:
  version: "2026-12_rev5"
  homepage: https://github.com/se-uhd/code-slop-skill
---

# Glossary

This skill identifies the concepts of a code repository, records one term for each concept in `GLOSSARY.md`, and
checks how the comments, the documents, the messages, and the identifiers name the concepts. It follows the method of
the ai-slop repository glossary. The authors of the project maintain the glossary, and the report records suggested
revisions of the other files. Preserve the distinctions that matter to the project and the prose about them.

## Client and paths

The skill works in Claude Code, Codex, and pi. `<skill-dir>` is the directory of this `SKILL.md`. The catalog is in the
first of `<skill-dir>/../../code-slop/catalog/` (the shared copy that `code-slop vendor` writes) and
`<skill-dir>/../../` (the plugin) that contains `rules/ai-slop/glossary-format.md`.

- `rules/ai-slop/glossary-format.md`: the glossary format, and the deficient definitions after ISO 704. Where this
  file names the scripts of ai-slop, use the commands below instead.
- `rules/ai-slop/general.md`: the terminology rules `G.one-term`, `G.define-once`, `G.distinct-synonyms`,
  `G.definition-form`, `G.no-coinages`, and `G.context-first`. With `--ste`, also read `rules/ai-slop/ste.md`, and
  apply its rule `T.one-meaning`.

Run the `code-slop` command line through its runner, with the path of the runner in each command:

```sh
CODE_SLOP_ROOT="$(git rev-parse --show-toplevel)" sh <skill-dir>/../../hooks/code-slop.sh <command>
```

The push guard of code-slop reads the runner at that path, so do not put the path into a variable. The runner starts the
jar that `$CODE_SLOP_JAR` points to or the jar that the mise configuration of the repository pins. When it cannot start
the jar, it prints a note that starts with `code-slop:` and exits 1. Then tell the user, and read the files with
`git grep` instead of the commands. Below, `code-slop <command>` stands for this command line.

- `glossary` prints a table of terms: the terms of the glossary, and the compounds in identifiers, such as
  `exemption comment` for `ExemptionComment`. Each row lists the uses in prose, the identifiers, the files, the status
  in the glossary, and the first use. A compound needs `--min-uses <n>` uses in prose (default 2).
- `glossary --check` checks the repository against the glossary. It fails on an avoided word that is also a term, and
  on each use of a word that a row avoids in every sense. It prints these candidates:
  - the uses of a word that a row avoids in one sense;
  - the identifiers that contain an avoided word;
  - the phrases that share the head noun of a term;
  - the compounds without an entry;
  - the definitions that a pattern marks as deficient.
- Both commands read the comments in every language that code-slop reads, the Markdown files, the prose in string
  literals outside the tests, and the identifiers. `--exclude <glob>,<glob>` and `[glossary] exclude` leave files out,
  and `--glossary <file>` selects another glossary file.

## Inputs and outputs

- No argument: build or update the glossary of the repository at the working directory, and check the repository.
- `--check`: read the existing glossary, and write only the report. Without a glossary, explain that a run without
  `--check` creates it, and stop.
- `--convert`: before the check, convert the existing glossary to the format and its definitions to the form of
  ISO 704, as in the section on existing glossaries in `rules/ai-slop/glossary-format.md`.
- `--exclude=<glob>` (repeatable): skip records and data, such as `docs/adr/*`.
- `--ste`: write the definitions and notes in Simplified Technical English (STE), and apply `T.one-meaning` to the key
  words.

The skill writes the glossary, except with `--check`, and `build/code-slop/glossary-report.md` with the `.gitignore` of
the report folder (step 6). It must not edit any other file of the repository.

## Workflow

1. **Read the text.** Run `code-slop glossary`, and save the table in a scratch directory outside the
   repository. List the directories of the repository with `git ls-files | sed 's|/[^/]*$||' | sort | uniq -c`, and
   sort them into the kinds of source of the ai-slop method. Defining sources hold the meanings of the terms: the
   README, `AGENTS.md`, `CLAUDE.md`, design documents, current decision records, and the doc comments of the main
   modules. Using sources use the terms: other documents, comments, messages, scripts, and tests. Records keep the terms
   of their date: the changelog, dated notes, decision records about a past state, and commit messages. Data is text
   that the project stores but did not write, such as fixtures and copies of other projects. Exclude the records and the
   data with `--exclude` in every later run, and name them in the scope section of the report.

2. **Identify the concepts.** Read in full the parts of the defining sources about the product and its terms.
   Search the using sources for the terms of the table and their variants. Identify the concepts that readers have to
   tell apart: the parts of the system, roles, data, states, commands, and named artifacts. For each concept, collect
   its terms and paraphrases with their locations, the passages that define it, and the identifiers that name it,
   which the table lists by compound. Compare meanings before you group names, because two modules can use one word
   for two concepts. Record a distinction that the sources leave unclear as an open question.

3. **Write or update the glossary.** Skip this step with `--check`. To choose a term, prefer an established term of
   the glossary, then an explicit definition in a defining source, then the wording that users see in the messages,
   then the most frequent term. Do not invent a label to replace several existing ones. Write the glossary in the
   format of `rules/ai-slop/glossary-format.md`, with the Code column. Write each definition in the form of
   `G.definition-form`: the superordinate concept without an article, the delimiting characteristics, and notes for
   the rest. Apply the substitution test to each definition. Mark a definition as proposed unless a defining source
   contains it. In an existing glossary, keep its structure, its definitions, and the edits of its authors, unless the
   user passes `--convert`.

4. **Vocabulary to avoid.** Put the competing names that the sources replace into the table of vocabulary to avoid,
   each with the sense in which the repository avoids it. A row with a scope that starts with `Retired`, the ai-slop
   word for retired vocabulary, avoids its words in every sense. When `[vocabulary] glossary` in the `code-slop.toml`
   of a repository names the glossary, the checks of code-slop fail on every use of such a word.
   `no-avoided-words-in-comments` checks comments, `no-avoided-words-in-markdown` checks Markdown files, and
   `no-avoided-words-in-messages` checks commit messages and messages. `[vocabulary] glossary-scope` sets another
   pattern for these rows. Every other row avoids a word in one sense, which only a reviewer can judge. A term of the
   glossary must never be vocabulary to avoid. In the glossary itself, `no-avoided-words-in-markdown` skips the words
   of the table, so that its notes can hold the old terms. A word of `[vocabulary.avoid]` that the table does not list
   needs `<!-- code-slop: allow no-avoided-words-in-markdown <reason> -->` on the line above the table.

5. **Check.** Run `code-slop glossary --check` with the exclusions of step 1. A violation is a defect unless
   you show that the row is wrong. In that case, report a revision of the row. Judge each candidate:
   - a use of a word that a row avoids in one sense: report the uses in the avoided sense;
   - an identifier with an avoided word: list it under author judgment with the files that declare it, because a
     rename is a refactoring;
   - a phrase that shares the head noun of a term: quote the passage that establishes the term and the passage with
     the phrase, and report the phrase when both passages name the same thing;
   - a compound without an entry: add it to the glossary when readers have to tell it apart, or leave it when it is an
     ordinary phrase;
   - a deficient definition: rewrite it in the form that the format requires, and name the clause of ISO 704 that
     `rules/ai-slop/glossary-format.md` gives for the defect.

   When a word appears in the avoided sense in more than about 20 places, report a few of them as findings, and put
   the count and the files under author judgment.

6. **Report.** Write the report to `build/code-slop/glossary-report.md` below the root, or to a path that the user
   names. Before you write it, create the report folder at the root, with a `.gitignore` that ignores every file in
   the folder:

   ```sh
   mkdir -p build/code-slop && printf '*\n' >build/code-slop/.gitignore
   ```

   Git then ignores the report even in a repository that does not ignore `build/`, so that the checks of the
   repository do not read it. Do not commit the report. The report must have these sections:
   - the scope: the repository, the commit, the glossary, the excluded records and data, and the version of
     code-slop;
   - the findings, grouped by file, each with the rule ID, the location, a verbatim quote, the suggested revision,
     and the reason;
   - the defects of the glossary;
   - the items requiring author judgment, with each proposed definition written in full.

   If the review does not confirm an issue, state that in the report.

7. **Answer.** Tell the user the paths of the glossary and the report, the main decisions on terms, and the open
   questions. Stop without committing or changing other files.
