# How do the rules of the catalogs get their names?

## Decision Metadata

### Status

Accepted

### Date

2026-11-29

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

Each catalog rule had an ID of one or two capital letters and a number, such as `I5` for a fixed sleep or `CM13` for
the avoided words in comments. The letters stood for the group of the rule. In a finding, an exemption comment, a
baseline row, and a configuration, a rule appeared only as this ID, so a reader had to look the rule up in the catalog
to know what it refuses. The prefix was the only link between a rule and its group, and the number after the first
letter ordered the findings of the writing rules on a line. `define-abbreviations` reported the IDs in the instructions
as abbreviations without a definition. No release of code-slop had the IDs yet, and the five consumers used them in
their exemption comments, baselines, configuration comments, and decision records.

## Considered Options

* Keep the IDs.
* Give each rule a key of a few words, and ship a file of the old IDs for the baseline guard, the comparison of the
  configurations, and a command that migrates a consumer.
* Give each rule a key of a few words, and do not keep an old ID after the rename.

## Decision(s)

The third option, because the first release has only keys, and a file of old IDs would stay in every release for a
form that no release had.

* A key names a rule or a group in lowercase words with hyphens, such as `fixed-sleep`. A rule key has 2 to 5 words. A
  group key has 1 to 5 words, and one word only when the title of the group has one word, such as `robustness`.
* In `plugins/code-slop/rules/<catalog>.toml`, the field `id` of each rule and each group holds the key. The field
  `group` of a rule holds its group, and a rule in a catalog without groups has no field `group`. The rename keeps the
  order of the rules, and the findings of the writing rules on one line keep the order of the catalog.
* The catalog check refuses:
  * a key that breaks this form, a key that two rules or groups share, and a key that a reference in
    `rules/references.toml` has;
  * a key with a common abbreviation of `define-abbreviations` in lowercase, and a key with a cardinal number word
    other than `one`, which can also mean a single thing;
  * a key with a phrase that a deterministic writing rule for documents finds;
  * a rule with a `group` that is not in its catalog, and a group without a rule;
  * an entry of a list `blocking` in `hooks/texts.toml` that does not name a writing rule;
  * a word in the form of an old ID in the files of the plugin.
* An old ID in an exemption comment, a baseline, or a configuration is an unknown name, as is any other name that no
  rule has. An exemption comment with an old ID is invalid, and the scan reports it as an error of `exemption-comment`,
  the key of the findings about an exemption comment itself.
* A finding gives the key of its rule, and the message of a writing rule keeps the title after the key, as in
  `(sentence-within-word-limit: <title>)`.

## Consequences

* Each consumer renames its exemption comments, its baseline rows, and the IDs in its configuration and its documents
  in one commit, after the release with the keys. The baseline guard of the hooks and
  `scan-tests --check-baseline-against` compare the renamed baseline with a base that still has the old IDs. Each
  renamed row therefore counts as a new entry, and the guard fails for that commit.
* A key is longer than an ID, so exemption comments and lines of prose that name a rule get longer. A consumer with a
  short line limit has to wrap them again.
* `define-abbreviations` no longer reports the rule names in the instructions.
