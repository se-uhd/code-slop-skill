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

Each rule of the catalogs had an ID of one or two capital letters and a number, such as `I5` for a fixed sleep or `CM13`
for the avoided words in comments, and the letters named the group of a rule. A finding, an exemption comment, a
baseline row, and a configuration named a rule by this ID, so a reader had to look the rule up in the catalog to know
what it refuses. The prefix of the ID was the only link between a rule and its group, and the number after the first
letter gave the order of the findings of the writing rules on a line. The rule `define-abbreviations` found the IDs in
the instructions as abbreviations without a definition. No release of code-slop had the IDs yet, and the five consumers
used them in their own exemption comments, baselines, comments of their configuration, and decision records.

## Considered Options

* Keep the IDs.
* Give each rule a key of a few words, and ship a file of the old IDs that the baseline guard, the comparison of the
  configurations, and a command that migrates a consumer read.
* Give each rule a key of a few words, and keep no old ID after the rename.

## Decision(s)

The third option, because the first release has only keys, and a file of old IDs would stay in every release for a
form that no release had.

* A key names a rule or a group in lowercase words with hyphens, such as `fixed-sleep`. The key of a rule has 2 to 5
  words, and the key of a group has 1 to 5 words, with one word only when the title of the group has one word, such as
  `robustness`.
* The field `id` of each rule and each group of `plugins/code-slop/rules/<catalog>.toml` holds the key. The field
  `group` of a rule holds its group, and a rule of a catalog without groups has no field `group`. The rename keeps the
  order of the rules, and the findings of the writing rules on one line keep the order of the catalog.
* The catalog check refuses a key that breaks its form, a key that two rules or groups share or that a reference of
  `rules/references.toml` has, and a key with a common abbreviation of `define-abbreviations` in lowercase or with a
  cardinal number word other than `one`, which also stands for a single thing. It also refuses a key with a phrase that
  a deterministic writing rule of documents finds, a rule that names no group of its catalog, a group without a rule, an
  entry of a list `blocking` of `hooks/texts.toml` that names no writing rule, and a word in the form of an old ID in
  the files of the plugin.
* An old ID in an exemption comment, a baseline, or a configuration is an unknown name, as any other name of no rule.
  An exemption comment with it is invalid, and the scan reports it as an error of `exemption-comment`, the name of the
  findings about an exemption comment itself.
* A finding names its rule by the key, and the message of a writing rule keeps the title after the key, as in
  `(sentence-within-word-limit: <title>)`.

## Consequences

* Each consumer renames its exemption comments, the rows of its baseline, and the IDs in its configuration and its
  documents in one commit, after the release with the keys. The baseline guard of the hooks and
  `scan-tests --check-baseline-against` compare the renamed baseline with a base that still has the old IDs, so each
  renamed row counts as a new entry, and the guard fails for that commit.
* A key is longer than an ID, so an exemption comment and a line of prose that name a rule get longer. A consumer with
  a short line limit wraps them again.
* `define-abbreviations` no longer finds the names of the rules in the instructions.
