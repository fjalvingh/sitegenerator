# CLAUDE.md

Guidance for Claude Code when working in this repository.

## What this is

sigeto is a small Java static site generator: Markdown in `content/` +
[jte](https://jte.gg/) templates in `templates/` -> static HTML in an output
directory. See `README.md` for the user-facing docs (CLI usage, site layout,
supported Markdown extensions). Read that first for behavior; this file is
about working on the generator's own source.

## Build & run

```
mvn clean package
java -jar target/sitegen-jar-with-dependencies.jar -i ../site -o ../site/_output
```

- Compiles with the Eclipse compiler (ecj) via `maven-compiler-plugin`, JDK 21.
- The site it generates is the project documentation in `../site` (Markdown in
  `../site/content`, templates in `../site/templates`); generating it is done
  only to test the documentation. Use it to exercise changes end-to-end rather
  than inventing a throwaway fixture site. `../site/_output` is generated
  output; don't hand-edit it.
- No test suite currently exists (no `src/test`). Verify changes by running
  the generator against `../site` and inspecting the produced HTML.

## Code layout

- `Main.java` — CLI entry point (args4j options), orchestrates the whole
  pipeline: scan content -> check markdown -> render each item -> copy
  template assets.
- `Content.java` / `ContentLevel.java` / `ContentItem.java` — the in-memory
  model of the site. `Content` scans `content/` recursively into a tree of
  `ContentLevel`s (directories) containing `ContentItem`s (files). Directories
  named `yyyymmdd` become blog entries (`ContentType.Blog`).
- `ContentInclude.java` — a content directory holding only an `include.txt`
  takes its content from the directory that file names: local, or inside a git
  repository cloned/updated into a cache. `Content.scanContent` swaps the
  scanned `File` but keeps the level's relative path, so everything keyed on
  relative paths (urls, links, menu) is unaware of it; `ContentLevel.getName()`
  therefore comes from the relative path, not the directory. The include is
  inherited by sub-levels (`ContentLevel.getInclude()`), which is how nesting
  is refused and how `MarkdownChecker` knows not to queue `LinkFix`es for
  sources that belong to another project.
- `MarkdownChecker.java` — wraps the commonmark `Parser`/`HtmlRenderer`,
  splits YAML front matter from Markdown, validates internal links/images
  against the `Content` model (build fails on dangling links), and extracts
  the page title from the first `#` heading. It also collects the anchors each
  page will render — its heading ids, computed exactly the way
  `HeadingAnchorExtension` computes them at render time, plus any `id="…"` in
  raw html — and checks every `#fragment` used in a link against them. That
  check is deferred to `checkAnchors()`, called from `Main` after all pages are
  scanned, because a link may point forward at a page not read yet.
- `Menu.java` / `MenuItem.java` — builds the site navigation tree from
  `Content` after the scan/check phase (`Content.complete()`), one `MenuItem`
  per page. Which part of that tree a page shows is decided by `PageModel`
  (`mustShowItem`/`isOpenItem`/`isCurrentItem`), not by the tree itself, so
  both menu variants show exactly the same menu.
- `MenuJsonWriter.java` — writes `menu.json` (the whole menu tree, with site
  root relative links) at the output root, for templates that build their menu
  in the browser. It is always written: the generator offers both the tree and
  the json, and the templates decide which one they use. See the "The site
  menu" section of `README.md`.
- `PageModel.java` — the object handed to `base.jte`; exposes rendered HTML,
  breadcrumbs, menu, tags, and `siteURL()` for computing relative links from
  the page's output directory, whatever its depth.
- `ContentTag.java` / `TagPage.java` — tags. `MarkdownChecker` registers the
  front matter `tags:` of every page on both the page and the (case
  insensitive) `ContentTag`; `Content.checkTags()` warns about tags written in
  more than one way. `Content.complete()` sorts the tags, gives them their
  anchors and creates the tag page, before the menu is built: the tag page is a
  `ContentFileType.Generated` `ContentItem` (no source file, not in the item
  map) that `Menu` appends to the top level, and that `Main` renders through
  `base.jte` with `TagPage.render()` as its content.
- `LinkUpdater.java` — rewrites `.md` links in the AST to point at the
  generated `.html` targets.
- `MoveMap.java` / `GitMoveScanner.java` / `LinkFix.java` /
  `SourceLinkFixer.java` / `RedirectWriter.java` — document move tracking.
  `GitMoveScanner` asks git for the renames below `content/` (committed and
  staged), `MoveMap` merges the document ones into the checked-in
  `<siteRoot>/redirects.tsv` and collapses move chains, `RedirectWriter` emits a meta-refresh page at each old URL,
  and `SourceLinkFixer` repairs links to moved documents in the `.md` sources
  (which is reported as an error so the build stops and the change gets
  committed). `MoveMap` holds two maps: the recorded moves that become
  redirects, which the `#moves` directive governs, and every rename git
  detected, which repairs source links whatever that directive says. A move
  nothing recorded at all is still found when the site holds exactly one
  document of that name (`Content.findPathsByName`), and reported as a guess.
  See the "Moved documents" section of `README.md`.
- `MdImgRenderer.java` — custom image node renderer (resolves/copies image
  resources relative to the current page).
- Custom commonmark extensions, one per subpackage, each following the same
  `Parser.ParserExtension` + `HtmlRenderer.HtmlRendererExtension` shape:
  - `tocextension/` — `[TOC ...]` table-of-contents macro.
  - `notifications/` — `!`-prefixed callout/admonition blocks.
  - `emojis/` — `:shortcode:` emoji, data-driven from
    `src/main/resources/emoji/emoji.csv`.
  - `tables/` — GFM table rendering.
  - `subsup/` — `~subscript~` and `^superscript^`. Its subscript half shares
    the `~` delimiter with strikethrough, so `StrikethroughExtension` is
    registered with `requireTwoTildes(true)`: commonmark refuses two delimiter
    processors claiming the same character with the same minimum length, and
    staggers them by length once they differ. The content may not hold
    whitespace, which is what keeps prose like "under ~/opt ... ~/opt" from
    turning into a subscript.
  - `figures/` — a paragraph holding nothing but images becomes one captioned
    `<figure>`, the caption being the images' alt texts joined. Like
    `plantuml/` this hooks in through a `PostProcessor`: whether a paragraph
    holds only images is a property of the paragraph, which only exists once
    it has been parsed. Consecutive image lines are one paragraph and so one
    figure on purpose — facing pages of a scanned manual are one illustration.
  - `blogextension/` — blog-entry-specific parsing/rendering.
  - `demos/` — `!demo(path)` iframe showing a page of the live application.
  - `variables/` — `${name}` variables. `VariableFile` loads the site's own
    definitions from `<siteRoot>/variables.properties`; `-Dname=value` on the
    command line overrides them, and `Main` picks `demo` out of the result as
    the base url the `!demo()` tags resolve against. The templates get the
    same values through `PageModel.variable(name)`, which returns null for an
    undefined name instead of failing the build.
  - `plantuml/` — ` ```plantuml ` fenced blocks, rendered to an svg/png file
    next to the page by the bundled PlantUML. This one hooks in through a
    `PostProcessor` rather than a block parser (commonmark already knows how to
    find a fenced block), and its renderer half is created per page because it
    writes files into that page's output directory; `PlantumlRenderCache` is
    shared between the check and the render phase so each distinct diagram is
    generated only once.
- `Util.java` — file IO helpers (copy, empty-dir, string IO).
- `vscode-sigeto/` — a small VS Code extension (plain JavaScript, no
  dependencies, no build) that teaches the VS Code Markdown preview the
  `~subscript~` / `^superscript^` syntax through `extendMarkdownIt`, so writing
  a page shows what the site will show. It is a second implementation of the
  same syntax, so the two have to be kept in step: `subsup.js` uses
  markdown-it's `scanDelims()` because that is markdown-it's implementation of
  the flanking rules commonmark-java applies to a delimiter processor. Verify a
  change to either side by rendering the same lines through both and diffing.
- `install-hooks.sh` + `githooks/sigeto-check.sh` — installs and implements the
  `pre-commit` / `pre-push` hooks for a *site* repository (not this one), which
  generate the site and refuse the commit when it does not build or when the
  generator had to record a move or repair a link. Configured through the site
  repository's git config (`sigeto.home`, `sigeto.siteroot`, `sigeto.output`).

## Conventions to follow

- Member field naming uses the `m_` prefix (e.g. `m_itemMap`); this is
  existing style throughout `src/main/java`, keep new fields consistent.
- Nullability is annotated explicitly with `org.eclipse.jdt.annotation`
  (`@NonNull` / `@Nullable`) — add these on new public fields/params/returns
  the same way existing code does, don't rely on default-non-null.
- Errors that should abort the build with a user-facing message use
  `MessageException`; don't throw raw `RuntimeException` for expected
  validation failures (e.g. missing content root, dangling link).
- Non-fatal validation problems accumulate as `Message` objects in an
  `errorList` and are all reported together (see `MarkdownChecker.scanContent`
  and `Main.run`) rather than failing on the first error — follow this
  pattern when adding new checks.
- New commonmark features should follow the existing extension pattern (own
  subpackage, `*Extension` implementing `ParserExtension`/
  `HtmlRendererExtension`, registered in `MarkdownChecker`'s `m_extList`) not
  be bolted directly onto `MarkdownChecker`.
- Html tag attributes for `HtmlWriter.tag()` must be built with
  `Util.attributes(name, value, ...)`, not `Map.of(...)`: `Map.of` randomizes
  its iteration order per JVM run, which makes the generated html differ
  between builds of the same site.
- Don't hand-edit anything under `_output/` directories — it's generated.
