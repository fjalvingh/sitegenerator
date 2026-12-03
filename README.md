# sigeto

A very simple static site generator that turns a tree of Markdown files into a
static HTML website. Written in Java, built on [commonmark-java](https://github.com/commonmark/commonmark-java)
for Markdown parsing and [jte](https://jte.gg/) for HTML page templates.

sigeto was written to generate the author's personal/hobby website (electronics
repair and retrocomputing articles), including a simple blog. It has no plugin
system, no config-file driven theming, and no live-reload server — you run it,
it produces a directory of `.html` files, and you publish that directory (e.g.
to GitHub Pages).

## Building

```
mvn clean package
```

This produces `target/sitegen-jar-with-dependencies.jar`, a self-contained
shaded jar (see the `maven-shade-plugin` configuration in `pom.xml`).

## Running

```
java -jar target/sitegen-jar-with-dependencies.jar -i <site-root> [-o <output-dir>]
```

- `-i` / `-input` (required): the root directory of the site source (see
  "Site layout" below).
- `-o` / `-output` (optional): where to write the generated site. Defaults to
  `<site-root>/_output`. The output directory is emptied before each run.
- `-Dname=value` (optional, repeatable): defines a variable the documentation
  can use as `${name}`, overriding the site's own `variables.properties`.
  `-D name=value` works as well. See "Variables" below.

Everything else the build needs is in the site itself, so a plain
`-i <site-root>` is the whole command line for a normal build.

The `testsite/` directory in this repository is a full example site (the
author's real site content) and can be used to try the generator out, e.g.:

```
mvn clean package
java -jar target/sitegen-jar-with-dependencies.jar -i testsite -o testsite/_output
```

## Site layout

A site source directory (the `-i` argument) must contain two subdirectories:

```
<site-root>/
  content/            all markdown source files and their resources
    index.md          the root page of the site
    some-article/
      index.md         an article, one directory per article
      photo.png         a resource used by that article
      sub-article/
        index.md         a nested article (a directory inside its parent)
    other-project/
      include.txt      an article whose content lives elsewhere (see below)
  templates/          jte templates and static theme assets (css, img, ...)
    base.jte           the main page template (required, invoked for every page)
    redirect.jte       optional template for moved-document redirect pages
    css/, img/, ...     copied verbatim into the output root
  redirects.tsv       the record of moved documents (generated, commit it)
  variables.properties  what the ${name} variables stand for (optional, commit it)
```

Rules:
- The content root must contain an `index.md`; this is the site's root page.
- Every article is a directory containing its own `index.md`. Sub-articles are
  subdirectories of that article directory, each with their own `index.md`.
  This keeps an article and all of the resources (images, PDFs, ...) it uses
  together in one directory.
- Any non-`.jte` file under `templates/` (CSS, images, fonts, ...) is copied
  as-is into the output, preserving its relative path.
- A directory whose name is exactly 8 digits in `yyyymmdd` form (year
  2024-2099) is treated as a **blog entry** rather than a regular article.
- A directory holding only an `include.txt` takes its content from another
  directory or git repository; see "Content included from elsewhere" below.

Markdown files (`.md`, `.mdown`) are rendered to `.html` files with the same
base name; every other file under `content/` is copied to the output
unchanged.

### Content included from elsewhere

The pages of one part of the site can live outside the site's own `content/`
directory. The typical case is a software project whose documentation is kept
in that project's own repository, next to its code, but should also be part of
the site - without copying it, and without it going stale.

To do that, give the part its directory in the site as usual, but put nothing
in it except a file called `include.txt` that says where the content really is:

```
content/
  software/
    index.md
    020-topological-router/
      include.txt         the only file here
```

`include.txt`:

```
# The router's documentation lives in its own repository
git@github.com:fjalvingh/topologicalrouter/docs
```

and in that repository:

```
topologicalrouter/
  src/...
  docs/
    index.md              becomes the page software/020-topological-router/index.html
    overview.png
    routing/
      index.md            becomes software/020-topological-router/routing/index.html
```

#### How it works

While scanning `content/`, the generator looks for an `include.txt` in each
directory. When it finds one, it scans the directory that file names *instead
of* the directory holding it, but keeps everything it finds at the place of the
directory holding it. So in the example the site has an article
`software/020-topological-router` exactly as if `docs/` had been copied there:

- The directory name in the site (`020-topological-router`) decides the url
  and the position in the menu. The name of the included directory (`docs`)
  plays no part.
- The included directory must have an `index.md` (or `index.mdown`); it
  becomes the page of that place in the site. Its subdirectories become
  sub-articles, its other files resources, following the normal rules of
  "Site layout" - including blog entries in `yyyymmdd` directories.
- Its pages get the same checks as every other page: dangling links, missing
  images, unknown `#anchors`, variables and tags.
- The pages take their created and modified dates from the git history of the
  repository they come from, or from the file system when they are not in one.

Each include is reported in the build output:

```
include: cloning git@github.com:fjalvingh/topologicalrouter into /home/me/.cache/sigeto/includes/github.com/fjalvingh/topologicalrouter
include: software/020-topological-router <- /home/me/.cache/sigeto/includes/github.com/fjalvingh/topologicalrouter/docs
```

#### Where the content can come from

`include.txt` holds exactly one location. Empty lines and lines starting with
`#` are ignored, so the file can say why the include is there.

| Location | Meaning |
|---|---|
| `~/git/router/WeaveRouter-java/docs` | a local directory, starting with `~/` |
| `/home/me/git/router/docs` | a local directory, absolute |
| `../../../router/docs` | a local directory, relative to the directory holding `include.txt` |
| `git@github.com:owner/repo/docs` | the directory `docs` inside a git repository, over ssh |
| `https://github.com/owner/repo/docs` | the same over https |
| `git@github.com:owner/repo` | the root of the repository itself |
| `git@host:group/sub/repo.git//docs` | `//` says where the repository ends and the directory starts |
| `git@github.com:owner/repo/docs#v2.0` | a branch or tag instead of the repository's default branch |
| `file:///srv/git/repo.git//docs` | a repository on this machine, mostly useful for trying things out |

Without `//`, the first two path segments are taken as the repository
(`owner/repo`, the GitHub and Codeberg layout) and the rest as the directory
inside it. For a server with deeper paths, such as a GitLab subgroup, use `//`.

A local directory is used as it is on disk, uncommitted changes included,
which makes it the convenient choice while writing. A git location only ever
shows what has been pushed to that branch, which makes it the right choice for
a site that is built elsewhere, or by someone else.

#### Git repositories and the cache

A git repository is cloned into a cache directory the first time it is needed:
`$XDG_CACHE_HOME/sigeto/includes/<host>/<repository>`, which is
`~/.cache/sigeto/includes/...` when `XDG_CACHE_HOME` is not set. Every build
then fetches that branch again and resets the clone to it, so the site always
shows what the repository holds at the moment it is built. Each repository is
fetched only once per build, however many includes point into it, and every
`#ref` gets a clone of its own.

- The clone is a full clone, not a shallow one, because the page dates come
  from the history of each file.
- Git is run with your own git and ssh configuration, so a private repository
  works when `git clone` of it works for you on the command line.
- When the update fails - no network, the server is down - the build goes on
  with the cached copy and prints a warning. When there is no cached copy yet,
  the build stops.
- The cache is only a copy: never edit files in it, the next build throws the
  changes away. To start afresh, delete the directory; the next build clones
  it again.

#### Writing pages that are included

The included pages are written in the other project, but they are rendered as
part of the site, so:

- Links and images are relative to the page's place *in the site*. Links that
  stay inside the included directory (`routing/index.md`, `overview.png`) work
  both in the site and when the repository is viewed on its own, e.g. on
  GitHub. Links that leave it (`../../index.md`, to another page of the site)
  only work in the site.
- A link to something in the project but outside the included directory (say
  `../src/Main.java`) cannot work in the site and fails the build; use a full
  `https://` url for that.
- The site's `${variables}` and its Markdown extensions work in included pages
  too, but the other project's own Markdown viewer will not know them.

#### Rules and limitations

- A directory with an `include.txt` may contain nothing else.
- Includes do not nest: an included tree may not contain an `include.txt`.
- Files and directories in an included tree whose name starts with `.` are
  skipped, so pointing at the root of a repository does not publish `.git` or
  an IDE's settings.
- Errors name a page by its place in the site
  (`software/020-topological-router/index.md(12)`); the file itself is in the
  included directory.
- Stale links are not repaired in included pages. Where the generator rewrites
  a link to a moved document in the site's own sources (see "Moved documents"),
  in an included page it only reports it, together with the real file, because
  that source belongs to another project - or is a cached clone whose changes
  the next update would discard. Change the link there and push it.
- Move tracking only looks at the site's own repository. Renaming a page
  inside the included project therefore gets no redirect page, and links in
  the site to its old name are reported as broken.
- A build with git includes needs network access (or a filled cache), and a
  change pushed to the included project only shows up in the site the next
  time the site is built.

## Markdown features

### Front matter

Pages can start with YAML front matter:

```
---
title: This is a title
menulocation: 10.5
---
# Page title
...
```

A `tags: foo, bar` (or YAML list) entry in the front matter tags the page
(see "Tags" below), and `menu: { hidden: true }` excludes a page from the
generated site menu.

### Page titles

A page's title is taken from the first `# heading` (h1) found in the
document. Don't use more than one h1 per page.

### Variables

`${name}` is replaced by whatever the build says the name stands for, verbatim:

```
The application lives at ${demo}, and its [home page](${demo}HomePage.ui) looks
like this. This is version ${release}.
```

Values come from `variables.properties` in the site root, one `name=value` per
line:

```
# What ${name} stands for; '#' starts a comment line.
demo=https://demo.example.org/demo
release=2.1
```

The value is the rest of the line, trimmed, taken exactly as it is written -
there are no escapes and no continuation lines, and the file is read as UTF-8.
A name may be defined only once. The file is optional; a site using no
variables needs none.

What a variable stands for is a property of the site, not of whoever runs the
generator, which is why it is a committed file rather than an option every run
has to repeat. `-Dname=value` on the command line overrides the file for one
build - that is how the same site is built against another installation of the
application it documents. There is no other source of values: variables are a
build parameter, not page metadata.

The page templates can use variables as well, through `model.variable("name")`.
That returns null for a name the build does not define, so a template can show
something only when a build sets it - for instance a `-Dbranch=preprd` that
only the builds publishing one site per branch pass:

```
!{String branch = model.variable("branch");}
...
@if(branch != null)<span class="ui-site-branch">${branch}</span>@endif
```

One name has a meaning to the generator itself: `demo` is the base url the
`!demo()` tags resolve against, see "Embedded application pages" below. It has
to be an `http://` or `https://` url.

Variables work in the text of a page and in link and image urls (including
their titles, the `<...>` form and `[ref]: url` definitions). A url is expanded
before it is checked, so `[x](${demo}HomePage.ui)` is an external link that is
left alone, while a variable expanding to a path inside `content/` is checked
and rewritten like any other internal link.

A name may contain letters, digits, `.`, `-` and `_`; anything else is not a
variable and is left alone, as is a `${` that is never closed. `${name}` inside
a code span or a code block is left alone too, and `\${name}` is the escape for
a `${` that is meant literally in running text.

A variable that is not defined is an error naming the file and the line, and
the build stops - a page silently showing a bare `${name}`, or a hole where a
url should be, looks like the documentation is broken.

### Table of contents

```
[TOC hierarchy]
```

generates a table of contents for the page; see the Flexmark TOC macro
documentation for the available options. Note that h1 headers (the page
title) are intentionally excluded from the generated TOC.

### Notifications / callout blocks

Lines starting with `!`, followed by an optional type flag, render as a
styled callout box:

| Prefix | Type    |
|--------|---------|
| `!i `  | info (default) |
| `!v `  | success |
| `!w` / `!! ` | warning |
| `!x` / `!e ` | error   |

### Embedded application pages

Documentation for an application is a lot more convincing when the application
itself is on the page. A line that is nothing but a `!demo()` tag becomes an
iframe showing one page of the live application:

```
!demo(to.etc.domuidemo.pages.HomePage.ui)
!demo(to.etc.domuidemo.pages.HomePage.ui, 1024, 640)
!demo(to.etc.domuidemo.pages.HomePage.ui, 100%)
```

The path in the tag is appended to the `${demo}` base url, with exactly one
slash between the two, so the documentation does not hard-code which
installation it is shown against - a local build, the public demo and a
customer's acceptance server are all the same source with a different `demo`
value. A path that is a full `http(s)://` url is used as it is written.

After the path come the width and then the height, both optional: a bare number
is pixels, anything else is used as a css length (`100%`, `40em`). Leaving one
out keeps its default, and the default size is **1280 by 800**.

The tag renders as

```html
<div class="ui-demo"><iframe class="ui-demo-frame" src="..." style="width: 1280px; height: 800px;" loading="lazy" title="..."></iframe></div>
```

so the stylesheet decides what happens on a screen narrower than the frame -
the wrapping div is there to be given `overflow-x: auto`, which keeps the
application at the size it is being demonstrated at instead of squashing it.

A page that uses `!demo()` in a site that defines no `demo` variable is an
error, naming the file and the line: a silently missing application page looks
like the documentation is broken. A width or height that is not a length is reported the
same way.

### Diagrams

A fenced code block whose info string is `plantuml` is not shown as code: its
content is handed to [PlantUML](https://plantuml.com/), and the diagram that
comes out is written next to the page as an image file and embedded in its
place.

````
```plantuml
Alice -> Bob: Authentication request
Bob --> Alice: Authentication response
```
````

The `@startuml` and `@enduml` lines may be left out — the fence already says
where the diagram starts and ends, and they are added back before PlantUML sees
the source. Writing them yourself is fine too, and is what a diagram needs when
it opens with something else (`@startmindmap`, `@startsalt`).

After the word `plantuml` come the options, all of them optional:

````
```plantuml png title="The login handshake"
```plantuml format=png
````

- the **image format**, as a bare `svg` or `png`, or as `format=svg` /
  `format=png`. The default is **svg**: a diagram is line art, so it stays sharp
  at any zoom and its file is smaller than the bitmap would be.
- **`title="..."`** — what the diagram shows. It becomes the image's `alt` text
  and its tooltip. Without it the `alt` text is "PlantUML diagram".

The image is written into the same output directory as the page that uses it,
named after that page: the second diagram on `data-binding.md` becomes
`data-binding-uml2.svg`. The block renders as

```html
<div class="ui-uml"><img src="data-binding-uml2.svg" alt="..." width="640" height="480"></div>
```

with the diagram's own size in the attributes, scaled down proportionally when
it is wider than 900 pixels, so the page does not jump about while the images
load. The wrapping div is what the stylesheet gets to work with — give it
`overflow-x: auto` to keep a wide diagram scrollable rather than squashed.

A diagram PlantUML cannot parse is an error naming the file and **the line
inside the block** the complaint is about, and it stops the build: publishing a
page with PlantUML's error drawing on it would be worse. An option that is not
an option is reported the same way. A diagram PlantUML *can* parse but complains
about - a deprecated construct, say - stops the build too: PlantUML would draw
its complaint into the image as a banner over the diagram, and a warning nobody
sees until it is on the website is a warning that never gets fixed.

Diagrams are generated once per build no matter how often the same source
appears, but they are the slowest thing the generator does — a site with a
hundred diagrams takes noticeably longer than one without.

PlantUML is bundled (the LGPL build, which is what can be shipped inside the
shaded jar), so nothing needs installing. It uses [Graphviz](https://graphviz.org/)
when `dot` is on the machine and falls back to its own built-in layout engine
when it is not; the two lay class-like diagrams out slightly differently, but
both work.

### Emoji

GitHub-style `:shortcode:` emoji are supported, backed by
`src/main/resources/emoji/emoji.csv`.

### GFM tables and strikethrough

Standard GitHub-flavored-Markdown tables (`MyTablesExtension`) and
`~~strikethrough~~` are supported, along with automatically generated heading
anchors. Strikethrough needs *two* tildes here; a single one is a subscript.

### Subscript and superscript

Text between single `~` becomes a `<sub>`, text between single `^` a `<sup>`:

```
H~2~O holds 2^16^ of them, and 170005~oct~ is the checksum.
```

```html
<p>H<sub>2</sub>O holds 2<sup>16</sup> of them, and 170005<sub>oct</sub> is the checksum.</p>
```

The text between the markers may not contain whitespace. A `~` or a `^` is far
more often just a tilde or a caret in running text ("install it under ~/opt",
"stop it with ^C") than it is a delimiter, and requiring that the two markers
sit around a single word is what keeps those from silently turning into a
subscript. `~two words~` stays exactly as written, markers and all.

The same commonmark flanking rules that govern `*emphasis*` apply, so an
opening marker must be followed by something other than punctuation unless it
is itself preceded by whitespace: `x^*i*^` does not work, `x^i^` and `at 23044
~(oct)~` do.

The VS Code Markdown preview knows neither of these out of the box; the
`vscode-sigeto/` extension in this repository teaches it both, see its README.

### Figures and captions

An image that stands alone in its paragraph is rendered as a `<figure>` rather
than as a bare `<img>` inside a `<p>`, and its alt text becomes the visible
`<figcaption>` below it:

```
![An early model in the 5 1/4" box, with the 11/10 badge on the right.](1110-1.png)
```

```html
<figure class="ui-figure">
  <img src="1110-1.png" alt="An early model in the 5 1/4&quot; box, …">
  <figcaption>An early model in the 5 1/4" box, …</figcaption>
</figure>
```

An image sharing its paragraph with text is left alone.

Images written on **consecutive lines** are one paragraph, and become one
figure holding both, with their alt texts joined into a single caption:

```
![The error table, codes 17 to 29.](errors1.png)
![The rest of it: codes 30 and 31.](errors2.png)
```

That is what writing them that way means — two scans of the facing pages of a
manual are one illustration, not two — so they share one frame and one caption.
Separate them with a blank line to get two independent figures instead.

The alt text does double duty deliberately. Keeping the caption in a separate
markdown title was tried first and abandoned: it is more to type for every
image, and the result is that captions do not get written. Writing the
sentence once, in the place the syntax already has for it, is what makes
captioning cheap enough to keep up with. An image with no alt text still
becomes a figure and gets the same framing, it just shows no caption.

Because the text is now read rather than only announced, it is worth writing
it as a sentence — "An early model in the 5 1/4\" box" rather than "pdp 11/10".

### Links, images and blogs

Internal links and images (`[text](other-page.md)`, `![alt](photo.png)`) are
checked at build time — the generator refuses to produce output if a link or
image points at a file that doesn't exist in `content/`. If the file was moved
rather than deleted the link is repaired in the source, see
[Moved documents](#moved-documents). Directories detected
as blog entries (see above) get additional blog-specific rendering (entry
listing, dates) via the blog extension.

A link may address a **place inside** a page rather than the page as a whole,
with the usual `#fragment`:

```
[the binding rules](../datatable/index.md#data-binding-in-a-table)
[the database](#the-database)
```

Those are checked too. The fragment must match something the target page
actually renders: the anchor of one of its headings — the heading text,
lowercased, as `[TOC]` and the heading anchors themselves produce it — or an
`id="…"` written in raw html in the markdown. A fragment that matches nothing
fails the build the way a dangling link does, and the message names the
anchor that comes closest:

```
Error components/…/rowrenderer/index.md(120)  Link link to unknown place in a
document: ../datatable/index.md#data-binding-in-a-tabel - did you mean
#data-binding-in-a-table?
```

Because a link can point forward at a page that has not been read yet, the
fragments are collected during the scan and checked once every page has been
scanned.

## Moved documents

Renaming or moving an article changes its URL, which breaks every link to it
that lives outside the site and cannot be fixed - search results, other
people's pages, forum posts. The generator keeps those links working.

At the start of every build it asks git which files it has seen renamed below
`content/`, and records each move in `redirects.tsv` in the site root:

```
# sigeto redirect map: <old path><TAB><new path>, relative to content/.
old-name/index.md	new-place/old-name/index.md
```

Only documents are recorded. An image or a pdf has no url of its own that a
redirect page could be served at, and it moves along with the article directory
it belongs to, so the ordinary link check covers it.

**Commit that file.** It is what keeps old URLs alive once the move scrolls out
of the history git can see (or when the content is copied into another
repository). It can also be edited by hand, which is the way to record moves
made before the site used a generator - or moves made without git. Moves that
chain (a page moved twice) are collapsed automatically, so every old location
points straight at the current one.

Two things then happen:

- **Old URLs keep working.** For every old location a small page is generated
  in the output that redirects to the document's current location, using a
  `meta refresh` plus a `canonical` link. This needs no server configuration,
  so it works on plain static hosting like Github Pages. If a location is
  filled with new content later on, that real page wins and no redirect is
  generated for it.
- **Stale links in your own sources are repaired.** A link or image in a
  markdown file that points at a moved document is rewritten in the source
  file to point at the new location. The build then reports each one and
  stops, so you can review the changes and commit them - after which the next
  build runs through cleanly:

```
Fixed 1 stale link(s) in 1 file(s) - please review and commit them
Error index.md(28)  Link link to moved document: hp-7470a-plotter/index.md is now at digital-tools/hp-7470a-plotter/index.md (fixed in the source; review and commit it)
```

If the content is not in a git repository nothing breaks; `redirects.tsv` is
then the only source of moves, and a site that has never had one gets no file
at all.

### When nothing recorded the move

Git only reports a rename once it is committed or staged, and only when it
still recognises the file afterwards. A directory moved in a file manager and
not yet added, or a page rewritten in the same step it was moved, is a delete
plus an unrelated new file as far as git is concerned - and then nothing says
where the document went.

The link is repaired anyway when the site itself can answer the question. A
document is known by its *name*: the name of its directory for an article
living in one of its own (`qcriteria` for `data/qcriteria/index.md`), the file
name for anything else. If exactly one document of that name exists anywhere in
the site, that is where the link is pointed:

```
Error data/index.md(11)  Link link to moved document: qcriteria/index.md - the only 'qcriteria' in the site is at ../newsection/qcriteria/index.md (fixed in the source; check it and commit it)
```

That is a guess rather than a recorded fact, which is why the build stops on it
like on any other repair: check it went to the right place before committing.
When the name is not unique nothing is changed at all and the candidates are
listed instead, to be picked from by hand:

```
Error data/index.md(11)  Link link to unknown document: qcriteria/index.md - there is a 'qcriteria' at components/qcriteria/index.md, newsection/qcriteria/index.md, but that is ambiguous so nothing was changed
```

A link to a name the site does not have at all is simply reported as broken,
the way it always was.

### Which renames get a redirect

A site that is still being built has no urls worth keeping: pages get moved
around while its structure is worked out, and turning every one of those moves
into a permanent redirect only preserves urls nobody ever used. A `#moves` line
in `redirects.tsv` says which of the renames git knows about are recorded, and
so get a redirect page:

```
#moves off              ignore all of them, while the site is being restructured
#moves since <commit>   only the renames made after <commit>
#moves all              every rename in the history (the default when the line is absent)
```

The line lives in `redirects.tsv` itself, so there is nothing else to keep in
sync, and it survives the rewrites the generator does of that file.

It decides one thing only: which old **urls** are kept alive. The site's own
links are repaired from every rename git detects whatever it says - a link
pointing at a document's old location is wrong regardless of what was decided
about the outside world, and leaving it to be found at build time is exactly
the reason it is worth fixing while a site is being restructured. The moves
already listed in the file also keep producing their redirect pages whatever
it says.

While it is off every build prints the commit to start from once the structure
has settled down:

```
Move tracking is off ('#moves off' in redirects.tsv): renames repair the links in the sources but get no redirect page. To start recording them from here on, make that line: #moves since 1029404
```

Replacing the line with that `#moves since <commit>` arms the tracking: the
reshuffling before that commit stays ignored, every move after it is recorded
as usual. A commit the repository does not have, or an option that is not one
of the three, fails the build rather than silently collecting nothing.

To turn tracking off for a site that has no `redirects.tsv` yet, create one
containing just the `#moves off` line.

To style the redirect pages, add a `redirect.jte` to `templates/`. It receives
a `RedirectModel` with `getTargetHref()` (the link to the new location,
relative to the old one) and `getTargetTitle()`. Without it a plain built-in
page is used.

## Checking the site before every commit

Because a move is only handled properly when the generator gets to see it, it
is worth running the generator before a commit is accepted rather than finding
out when the site is published. `install-hooks.sh` installs git hooks in a site
repository that do exactly that. Run it from the root of the site repository:

```
sitegenerator/install-hooks.sh
```

It finds the site source (the directory holding `content/` and `templates/`),
records where it and the generator live in the repository's git config, and
installs a `pre-commit` and a `pre-push` hook. From then on:

- A commit that touches the site generates the site first, and is refused when
  the site does not build - a dangling link, a broken template.
- When the generator records a move in `redirects.tsv` or repairs a link in the
  sources, the commit is refused too, listing what it changed, so you review it
  and `git add` it before committing again. A move is therefore always
  committed together with its redirect record and its repaired links.
- Pushing runs the same check over the whole site, catching anything that got
  in with `--no-verify`.
- A commit that does not touch the site is not checked at all.
- The generator jar is built with maven if it is missing or older than its own
  sources, so a freshly cloned or updated submodule needs no separate build.
- Pages included from another repository (see "Content included from
  elsewhere") are fetched and checked as part of the build, but a change in that
  repository does not trigger the hook: it is only checked the next time the
  site itself is committed or built.

Moves that are only staged are picked up as well: `git mv` an article and the
very next commit already knows the document moved, rather than reporting every
link to it as broken.

Options:

```
sitegenerator/install-hooks.sh [--repo <dir>] [--site-root <dir>]
                              [--output <dir>] [--force] [--uninstall]
```

The hook needs no options of its own: everything the build needs is in the site
directory it is given. Extra generator options can still be passed in the
`SIGETO_ARGS` environment variable, put where the hook will see it (the
repository's `.git/hooks` environment, or your shell profile):

```
export SIGETO_ARGS='-Drelease=2.2-SNAPSHOT'
```

An existing hook that this script did not write is never replaced without
`--force`, which keeps it as `<hook>.bak` and puts it back on `--uninstall`.
As always with git hooks, `git commit --no-verify` and `git push --no-verify`
skip them.

## The site menu

After all content has been scanned and all page titles are known, the generator
builds a menu tree from the content tree: one `MenuItem` per page, nested the
way the content directories are nested. A page's front matter can adjust its
entry:

```
---
menu:
  title: Short menu title      # instead of the page's own title
  sort: 30                     # where the page sits among its siblings
  hidden: true                 # leave this page (and everything below it) out
---
```

### The order of the items in a level

Inside one level, **the pages that have a sort order come first**, in that
order, and **the pages without one come after them**, sorted by title. Numeric
sort orders are compared as numbers, so `100` sorts after `20`; a sort order
that is not a number is compared as text and sorts after the numeric ones.

A page gets its sort order in one of two ways:

- the **name of its directory starting with a number and a dash**, like
  `20-using-components`. The number is the sort order; it is not part of the
  page's url, which keeps the whole name, and not part of its title.
- the front matter's `menu.sort`, which **wins** over a number in the name.

So a level whose pages are ordered entirely by their directory names needs no
front matter at all, and a single page can still be moved somewhere else in
that order by giving it a `menu.sort`. Pages that have neither simply follow
in alphabetical order.

The menu shown on a page is always the same one, regardless of how it is
rendered: **all top level items**, plus **the children of every item on the
path from the top down to the page being shown** - so a page shows everything
above it, all of its siblings, and its own sub-pages. The rest of the tree
stays collapsed, which keeps the menu of a large site readable.

Both ways of getting that menu into the site are always available - the
generator hands the menu tree to every page *and* writes it to `menu.json` -
so which one is used is entirely up to the site's templates.

### Generated into the page

`base.jte` generates the menu into every page itself, using the tree in the
`PageModel`:

```
@template.menuitem(model, model.getMenuRoot())
```

with `menuitem.jte` walking the tree (see `testsite/templates/menuitem.jte`):

- `model.getMenuRoot()` - the invisible root; its children are the top level
  items, and its own page is the site's root page.
- `item.getSubItemList()`, `item.getTitle()`, `item.hasChildren()`,
  `item.getItemLevel()` - the tree itself.
- `model.mustShowItem(item)` - is this item part of the menu for this page?
- `model.isOpenItem(item)` - is it on the path to this page, i.e. do its
  children need to be shown?
- `model.isCurrentItem(item)` - is it the page being rendered?
- `model.menuHref(item)` - the link to the item's page, relative to the page
  being rendered.

This needs no javascript and works on any static host, at the cost of a copy of
the (visible part of the) menu inside every generated page.

### Built in the browser

The generator also writes the whole menu tree to `menu.json` in the output
root:

```json
{
  "items": [
    {"title": "Amplifiers", "href": "amplifiers/index.html"},
    {"title": "Digital (measurement) tools", "href": "digital-tools/index.html", "items": [
      {"title": "HP 1600A Logic Analyzer", "href": "digital-tools/hp-1600a-logic-analyzer/index.html"}
    ]}
  ]
}
```

The `href`s in it are relative to the site root. A template that wants this
variant emits an empty container plus the script that fills it, instead of the
generated menu:

```
<nav id="ui-menu" class="ui-menu" data-menu='${model.getMenuJsonHref()}'
     data-root='${model.getSiteRootHref()}' data-current='${model.getCurrentPagePath()}'></nav>
<script src='${model.siteURL("js/menu.js")}'></script>
```

- `model.getMenuJsonHref()` - the link to `menu.json` from this page.
- `model.getSiteRootHref()` - the prefix that gets you from this page back to
  the site root, to turn the paths in `menu.json` into links.
- `model.getCurrentPagePath()` - this page's own site root relative path, so
  the script can find it in the menu.

`testsite/templates/js/menu.js` is an example of such a script; it builds the
same menu the generated variant does. `testsite/templates/base.jte` shows how
a template can keep both and switch between them with a single flag. Note that
browsers do not allow
`fetch()` on `file://` urls, so this variant has to be tested through a web
server (`python3 -m http.server` in the output directory will do).

## Tags

A page is tagged in its front matter, either as a comma separated list or as a
YAML list:

```
---
tags: database, security
---
```

Tags are case insensitive: `API` and `api` are the same tag. It is shown with
the spelling most of its pages use, and the build warns about such a tag,
naming the pages that spell it differently, so that can be fixed in the source.

When at least one page has a tag, the generator writes a **tag page** to
`tags.html` at the site root, and adds it as the **last item of the top level
of the menu**, whatever the order of the other items there (and in `menu.json`
too). Nothing in `content/` may be published at `tags.html` itself; the build
stops when something is. The page is rendered through `base.jte` like any other
page, with this content:

```html
<h1>Tags</h1>
<div class="ui-tag-cloud">
<a class="ui-tag ui-tag-w3" href="#tag-database" title="3 pages">database</a>
...
</div>
<h2 class="ui-tag-title" id="tag-database">database</h2>
<ul class="ui-tag-pages">
<li><a href="...">Page title</a></li>
...
</ul>
...
```

The cloud lists all tags alphabetically, each linking to its own section below
it, which lists the pages having that tag by title. `ui-tag-w1` to
`ui-tag-w5` say how much a tag is used, from the least used tag of the site to
the most used one, on a logarithmic scale so that a tag used everywhere does
not reduce all others to the same smallest size. How that looks is up to the
site's css.

Templates get the tags through the `PageModel`:

- `model.getTagList()` - the tags of the page being rendered, in the order its
  front matter lists them; `tag.getName()` is the name to show.
- `model.tagHref(tag)` - the link to that tag's section on the tag page.
- `model.getTagPageHref()` - the link to the tag page, null when the site has
  no tags.
- `model.isGenerated()` - T for a page the generator made itself, like the tag
  page, rather than one written in `content/`. A template can use it to keep
  such a page out of a search index, as it only repeats what the real pages
  say.

## Templates

Templates are [jte](https://jte.gg/) files. `base.jte` is rendered once per
content page and receives a `PageModel` with the rendered page content,
breadcrumb path, page title, and site menu (see "The site menu" above).
Anything else under `templates/` (CSS, images, JS) is copied verbatim into the
generated site.
