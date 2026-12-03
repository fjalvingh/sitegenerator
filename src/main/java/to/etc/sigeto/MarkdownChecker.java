package to.etc.sigeto;

import org.commonmark.Extension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.heading.anchor.HeadingAnchorExtension;
import org.commonmark.ext.heading.anchor.IdGenerator;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.node.SourceSpan;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.renderer.text.TextContentRenderer;
import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.Nullable;
import org.yaml.snakeyaml.Yaml;
import to.etc.sigeto.blogextension.BlogExtension;
import to.etc.sigeto.demos.DemoBlock;
import to.etc.sigeto.demos.DemoExtension;
import to.etc.sigeto.emojis.EmojiExtension;
import to.etc.sigeto.figures.FigureExtension;
import to.etc.sigeto.notifications.NotificationsExtension;
import to.etc.sigeto.plantuml.PlantumlBlock;
import to.etc.sigeto.plantuml.PlantumlExtension;
import to.etc.sigeto.plantuml.PlantumlImage;
import to.etc.sigeto.plantuml.PlantumlRenderCache;
import to.etc.sigeto.subsup.SubSupExtension;
import to.etc.sigeto.tables.MyTablesExtension;
import to.etc.sigeto.tocextension.TocExtension;
import to.etc.sigeto.utils.Pair;
import to.etc.sigeto.variables.VariableExpander;
import to.etc.sigeto.variables.VariableFile;
import to.etc.sigeto.variables.VariableExtension;
import to.etc.sigeto.variables.VariableNode;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.LineNumberReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Consumer;
import java.util.function.Function;

public class MarkdownChecker {
	@NonNull
	private final Parser m_parser;

	private final Content m_content;

	@NonNull
	private final MoveMap m_moveMap;

	private final List<Extension> m_extList;

	//@NonNull
	//private final HtmlRenderer m_renderer;

	private ContentItem m_currentItem;

	private List<Message> m_errorList;

	/**
	 * The links found pointing at documents that have moved, to be repaired in
	 * the sources by {@link SourceLinkFixer}.
	 */
	private final List<LinkFix> m_linkFixList = new ArrayList<>();

	/**
	 * The number of lines {@link #parse(File)} removed from the front of the
	 * file (front matter and the blank lines before it), needed to map the
	 * parser's line numbers back onto the real source file.
	 */
	private int m_lineOffset;

	private final Yaml m_yaml = new Yaml();

	private TextContentRenderer m_textRenderer = new TextContentRenderer.Builder()
		.extensions(List.of(SubSupExtension.create()))
		.build();

	/** The ${demo} base url that "!demo(path)" tags resolve against, null when the site defined none. */
	@Nullable
	private final String m_includeBase;

	/** The root of the generated site, where the diagrams of "```plantuml" blocks are written. */
	@NonNull
	private final File m_outputRoot;

	/** The diagrams generated so far, which the check and the render phase share. */
	@NonNull
	private final PlantumlRenderCache m_plantumlCache = new PlantumlRenderCache();

	/** What a "${name}" variable stands for; returns null for a name that is not defined. */
	@NonNull
	private final Function<String, String> m_variables;

	/**
	 * For every link or image in the document last parsed that used a variable
	 * in its url: the url as it is written in the source file.
	 */
	private final Map<Node, String> m_sourceUrlMap = new IdentityHashMap<>();

	/**
	 * For every link or image in the document last parsed whose url used
	 * variables that are not defined: those names.
	 */
	private final Map<Node, List<String>> m_unknownUrlVariableMap = new IdentityHashMap<>();

	public MarkdownChecker(Content content, @NonNull File outputRoot, @NonNull MoveMap moveMap, @Nullable String includeBase, @NonNull Function<String, String> variables) {
		m_content = content;
		m_outputRoot = outputRoot;
		m_moveMap = moveMap;
		m_includeBase = includeBase;
		m_variables = variables;
		m_extList = List.of(
			MyTablesExtension.create(),
			StrikethroughExtension.builder().requireTwoTildes(true).build(),		// "~x~" is a subscript, see SubSupExtension
			SubSupExtension.create(),
			TocExtension.create(),
			HeadingAnchorExtension.create(),
			NotificationsExtension.create(),
			FigureExtension.create(),
			EmojiExtension.create(),
			DemoExtension.create(includeBase),
			PlantumlExtension.create(m_plantumlCache),
			VariableExtension.create(variables)
		);

		List<Extension> extList = new ArrayList<>(m_extList);
		extList.add(BlogExtension.create());
		m_parser = Parser.builder()
			.extensions(extList)
			.includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)		// Needed to report and repair links by line
			.build();
	}

	private boolean m_debug;

	/**
	 * Render the actual content, writing to the item's own natural output directory.
	 */
	public String renderContent(ContentItem item) throws Exception {
		return renderContent(item, item.getDirectoryPath());
	}

	/**
	 * Render the actual content for output at outputDir, which need not be the
	 * item's own natural directory - this is used to render a story-nested blog
	 * entry a second time into the sitewide global blog timeline namespace.
	 */
	public String renderContent(ContentItem item, String outputDir) throws Exception {
		if(item.getFileType() != ContentFileType.Markdown)
			throw new IllegalStateException(item + " is not markdown");
		m_currentItem = item;
		Pair<Node, String> result = parse(item.getFile());
		Node doc = result.getFirst();

		doc.accept(new LinkUpdater(item, outputDir));

		m_debug = item.getType() == ContentType.Blog;

		//if(m_currentItem.getName().startsWith("hp-16702"))
		//	System.out.println();

		List<Extension> extList = new ArrayList<>(m_extList);
		extList.add(BlogExtension.create(item, outputDir));
		extList.add(PlantumlExtension.create(m_plantumlCache, m_outputRoot, outputDir, Util.getFilenameSansExtension(item.getName())));
		HtmlRenderer renderer = HtmlRenderer.builder()
			.extensions(extList)
			.nodeRendererFactory(ctx -> new MdImgRenderer(item, outputDir, ctx))
			.build();
		return renderer.render(doc);
	}

	/**
	 * Pre-scan the content and report any errors.
	 */
	public void scanContent(List<Message> errorList, ContentItem item) throws Exception {
		m_errorList = errorList;
		m_currentItem = item;
		m_idGenerator = new IdGenerator.Builder().build();		// Anchors are numbered per document
		//System.out.println("Pre-parsing " + item.getRelativePath());
		if(item.getFileType() != ContentFileType.Markdown)
			throw new IllegalStateException(item + " is not markdown");
		Pair<Node, String> result = parse(item.getFile());
		Node doc = result.getFirst();
		walkNode(doc, node -> {
			checkNode(node);
		});

		String yamlText = result.getSecond();
		if(null != yamlText && !yamlText.isBlank()) {
			Map<String, Object> map = m_yaml.load(yamlText);
			item.setFrontMatter(map);

			//-- Handle metadata
			Object o = map.get("tags");

			if(o instanceof String) {
				appendTagString(item, (String) o);
			} else if(o instanceof List<?>) {
				List<?> list = (List<?>) o;
				for(Object object : list) {
					if(object instanceof String) {
						appendTagString(item, (String) object);
					} else {
						m_errorList.add(new Message(item, 0, MsgType.Error, "Unexpected type in tags"));
					}
				}
			} else if(o == null) {
				//-- Skip
			} else
				m_errorList.add(new Message(item, 0, MsgType.Error, "Unexpected type in tags"));
		}
	}

	/**
	 * Tag the page with every tag in a comma separated list. Tags are case
	 * insensitive, so a tag written differently elsewhere is the same tag; see
	 * {@link Content#checkTags(List)}.
	 */
	private void appendTagString(ContentItem item, String text) {
		if(text.isBlank())
			return;
		for(String s : text.split(",")) {
			s = s.trim();
			if(!s.isBlank()) {
				ContentTag tag = m_content.getTag(s);
				if(item.addTag(tag)) {
					tag.addItem(item, s);
				}
			}
		}
	}

	private enum Segment {
		beforeMd,
		inYaml,
		inMarkdown,
	}

	private Pair<Node, String> parse(File file) throws Exception {
		StringBuilder yaml = new StringBuilder();
		StringBuilder markdown = new StringBuilder();
		int skippedLines = 0;

		Segment seg = Segment.beforeMd;
		try(LineNumberReader reader = new LineNumberReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
			String line;
			while(null != (line = reader.readLine())) {
				if(seg != Segment.inMarkdown) {
					skippedLines++;								// Blank lines and front matter never reach the parser
				}
				switch(seg){
					default:
						throw new IllegalStateException(seg + " ??");

					case beforeMd:
						if(!line.isBlank()) {
							//-- We have data...
							if(line.trim().startsWith("---")) {
								//-- Front matter found -> yaml mode
								seg = Segment.inYaml;
							} else {
								//-- Not fron matter; must be 1st markdown thingy.
								markdown.append(line).append("\n");
								seg = Segment.inMarkdown;
								skippedLines--;						// This line IS passed to the parser
							}
						}
						break;

					case inYaml:
						if(line.trim().startsWith("---")) {
							//-- End of yaml block. Move to markdown
							seg = Segment.inMarkdown;
						} else {
							yaml.append(line).append("\n");
						}
						break;

					case inMarkdown:
						markdown.append(line).append("\n");
						break;
				}
			}
		}

		//-- Parse frontmatter if present
		m_lineOffset = skippedLines;
		Node doc = m_parser.parse(markdown.toString());

		//-- Urls are not part of the inline parse, so expand their variables here, before anything uses them
		m_sourceUrlMap.clear();
		m_unknownUrlVariableMap.clear();
		doc.accept(new VariableExpander(m_variables, m_sourceUrlMap, m_unknownUrlVariableMap));
		return new Pair<>(doc, yaml.toString());
	}


	/** Hands out the heading anchors of the document being scanned, exactly as the renderer will. */
	private IdGenerator m_idGenerator = new IdGenerator.Builder().build();

	private void checkNode(Node node) {
		if(node instanceof Link) {
			checkLink((Link) node);
		} else if(node instanceof Image) {
			checkImage((Image) node);
		} else if(node instanceof DemoBlock) {
			checkDemo((DemoBlock) node);
		} else if(node instanceof PlantumlBlock) {
			checkPlantuml((PlantumlBlock) node);
		} else if(node instanceof VariableNode) {
			checkVariable((VariableNode) node);
		} else if(node instanceof Heading) {
			Heading heading = (Heading) node;
			if(m_currentItem.getPageTitle() == null) {
				String hdr = m_textRenderer.render(heading);
				m_currentItem.setPageTitle(hdr);
			}
			m_currentItem.addAnchor(headingAnchor(heading));
		} else if(node instanceof HtmlBlock) {
			collectHtmlAnchors(((HtmlBlock) node).getLiteral());
		} else if(node instanceof HtmlInline) {
			collectHtmlAnchors(((HtmlInline) node).getLiteral());
		}
	}

	/**
	 * The anchor a heading will get, calculated the way HeadingAnchorExtension
	 * calculates it when the page is rendered: the text and code inside the
	 * heading, trimmed and lowercased, through the same {@link IdGenerator}.
	 * The generator is per document and remembers what it handed out, so two
	 * headings with the same text get the same distinct ids here as there.
	 */
	private String headingAnchor(Heading heading) {
		StringBuilder sb = new StringBuilder();
		heading.accept(new AbstractVisitor() {
			@Override
			public void visit(Text text) {
				sb.append(text.getLiteral());
			}

			@Override
			public void visit(Code code) {
				sb.append(code.getLiteral());
			}
		});
		return m_idGenerator.generateId(sb.toString().trim().toLowerCase());
	}

	/** id="..." or id='...' written in raw html in the markdown - the older pages anchor sections that way. */
	static private final Pattern HTML_ID_PATTERN = Pattern.compile("\\bid\\s*=\\s*[\"']([^\"']+)[\"']");

	private void collectHtmlAnchors(String html) {
		Matcher m = HTML_ID_PATTERN.matcher(html);
		while(m.find()) {
			m_currentItem.addAnchor(m.group(1));
		}
	}

	/**
	 * A variable that is not defined would leave a literal "${name}" on the
	 * page, which looks like the documentation is broken - so it stops the
	 * build, naming the file and the line, the way a dangling link does.
	 */
	private void checkVariable(VariableNode variable) {
		if(null == m_variables.apply(variable.getName())) {
			m_errorList.add(new Message(m_currentItem, lineNumber(variable), MsgType.Error, unknownVariable(variable.getName())));
		}
	}

	private static String unknownVariable(String name) {
		return "unknown variable ${" + name + "}: define it in " + VariableFile.FILENAME + " in the site root, or with -D" + name + "=<value>";
	}

	/**
	 * A "!demo(path)" tag can only be rendered when the build knows what to
	 * resolve its path against, so a page using one in a site that defines no
	 * ${demo} is an error - silently leaving a hole in the page would be worse.
	 */
	private void checkDemo(DemoBlock demo) {
		if(null == m_includeBase) {
			m_errorList.add(new Message(m_currentItem, lineNumber(demo), MsgType.Error,
				"!demo(" + demo.getPath() + ") needs a base url for the application: define 'demo=<url>' in " + VariableFile.FILENAME + " in the site root"));
			return;
		}
		String problem = DemoBlock.checkSize(demo.getWidth(), "width");
		if(null == problem) {
			problem = DemoBlock.checkSize(demo.getHeight(), "height");
		}
		if(null != problem) {
			m_errorList.add(new Message(m_currentItem, lineNumber(demo), MsgType.Error, problem));
		}
	}

	/**
	 * Generate the diagram of a "```plantuml" block now, so that a diagram
	 * PlantUML cannot make anything of stops the build naming the line it is
	 * on - rather than publishing a page with PlantUML's error drawing on it.
	 * The generated image is kept, so rendering the page does not redo it.
	 */
	private void checkPlantuml(PlantumlBlock block) {
		String problem = block.getOptionError();
		if(null != problem) {
			m_errorList.add(new Message(m_currentItem, lineNumber(block), MsgType.Error, problem));
			return;
		}
		PlantumlImage image = m_plantumlCache.getImage(block);
		String error = image.getError();
		if(null == error)
			return;
		m_errorList.add(new Message(m_currentItem, plantumlLine(block, image), MsgType.Error, PlantumlBlock.INFO_WORD + ": " + error));
	}

	/**
	 * The line in the source file the diagram's error is on: the line inside
	 * the block PlantUML complains about, mapped back over the fence line and
	 * the "@startuml" that was added when the block did not have one. Falls
	 * back to the block's own line when the error is not about one line.
	 */
	private int plantumlLine(PlantumlBlock block, PlantumlImage image) {
		int blockLine = lineNumber(block);
		int errorLine = image.getErrorLine();
		if(blockLine == 0 || errorLine == PlantumlImage.NO_LINE)
			return blockLine;
		int line = blockLine + 1 + errorLine - block.getPrefixLines();
		return line < blockLine ? blockLine : line;
	}

	private void checkImage(Image image) {
		if(reportUnknownUrlVariables(image, "Image"))
			return;
		checkReference(image, image.getDestination(), "Image");
	}

	/**
	 * Check that the thing linked to does exist (if internal), and
	 * replace it with a html link to the generated page.
	 */
	private void checkLink(Link link) {
		if(reportUnknownUrlVariables(link, "Link"))
			return;
		checkReference(link, link.getDestination(), "Link");
	}

	/**
	 * Report the variables used in this node's url that are not defined, and
	 * say whether there were any. The url cannot be resolved when there are,
	 * so it is not checked any further: that would only add a second,
	 * confusing error about a document that does not exist.
	 */
	private boolean reportUnknownUrlVariables(Node node, String kind) {
		List<String> unknownList = m_unknownUrlVariableMap.get(node);
		if(null == unknownList)
			return false;
		for(String name : unknownList) {
			m_errorList.add(new Message(m_currentItem, lineNumber(node), MsgType.Error, kind + " url uses " + unknownVariable(name)));
		}
		return true;
	}

	private void checkReference(Node node, String url, String kind) {
		if(url.startsWith("#")) {
			//-- A link into this page itself: the anchor is all there is to check.
			String fragment = Content.fragmentPart(url);
			if(null != fragment)
				m_anchorCheckList.add(new AnchorCheck(m_currentItem, lineNumber(node), m_currentItem, fragment, sourceUrl(node, url), kind));
			return;
		}

		String path = m_currentItem.resolveURL(url);
		if(null == path)												// External link: not ours to check
			return;

		ContentItem item = m_content.findItem(path);
		if(null == item) {
			checkMovedReference(node, url, path, kind);
			return;
		}
		m_currentItem.addUsedItem(item, url);

		//-- A "#fragment" addresses a place inside that document; it can only be checked once every
		//-- document has been scanned, so remember it for the second pass.
		String fragment = Content.fragmentPart(url);
		if(null != fragment && item.getFileType() == ContentFileType.Markdown)
			m_anchorCheckList.add(new AnchorCheck(m_currentItem, lineNumber(node), item, fragment, sourceUrl(node, url), kind));
	}

	/*----------------------------------------------------------------------*/
	/*	CODING:	Anchors: checked after everything has been scanned	*/
	/*----------------------------------------------------------------------*/

	/** One "#fragment" used in a link, to be checked once the page it points at has been scanned. */
	private static final class AnchorCheck {
		private final ContentItem m_source;

		private final int m_line;

		private final ContentItem m_target;

		private final String m_anchor;

		private final String m_url;

		private final String m_kind;

		AnchorCheck(ContentItem source, int line, ContentItem target, String anchor, String url, String kind) {
			m_source = source;
			m_line = line;
			m_target = target;
			m_anchor = anchor;
			m_url = url;
			m_kind = kind;
		}
	}

	private final List<AnchorCheck> m_anchorCheckList = new ArrayList<>();

	/**
	 * Report every "#fragment" that addresses a place which is not there. This
	 * can only be done when all documents have been scanned, because a link may
	 * point forward at a page that has not been read yet.
	 */
	public void checkAnchors(List<Message> errorList) {
		for(AnchorCheck check : m_anchorCheckList) {
			if(check.m_target.hasAnchor(check.m_anchor))
				continue;
			String message = check.m_kind + " link to unknown place in a document: " + check.m_url;
			String near = nearestAnchor(check.m_target, check.m_anchor);
			if(null != near)
				message += " - did you mean #" + near + "?";
			errorList.add(new Message(check.m_source, check.m_line, MsgType.Error, message));
		}
		m_anchorCheckList.clear();
	}

	/**
	 * An anchor of the target page that looks like the one that was asked for,
	 * to make the error useful when a heading was reworded slightly or the name
	 * was mistyped. The best match wins: one that contains the other, or else
	 * the one sharing the longest prefix - provided that is most of the name.
	 */
	@Nullable
	private String nearestAnchor(ContentItem item, String anchor) {
		String best = null;
		int bestScore = 0;
		for(String candidate : item.getAnchorSet()) {
			int score;
			if(candidate.contains(anchor) || anchor.contains(candidate)) {
				score = Math.min(candidate.length(), anchor.length());
			} else {
				score = commonPrefixLength(candidate, anchor);
				if(score * 2 < Math.max(candidate.length(), anchor.length()))
					continue;								// Too little in common to be a suggestion
			}
			if(score > bestScore) {
				bestScore = score;
				best = candidate;
			}
		}
		return best;
	}

	static private int commonPrefixLength(String a, String b) {
		int max = Math.min(a.length(), b.length());
		int i = 0;
		while(i < max && a.charAt(i) == b.charAt(i)) {
			i++;
		}
		return i;
	}

	/**
	 * A link to something that is not there (any more). If the document it
	 * addresses can be found back - because a move was recorded for it, or
	 * because exactly one document of that name exists elsewhere in the site -
	 * then rewrite the link in the source (see {@link SourceLinkFixer}) - but
	 * still report it as an error, so that the build stops and the change gets
	 * reviewed and committed before the site is published.
	 */
	/**
	 * Queue the repair of a stale link in the current page's source. Pages
	 * included from elsewhere (see {@link ContentInclude}) are not repaired:
	 * their source belongs to another project, or is a cached clone that the
	 * next update would overwrite. Returns false when nothing was queued.
	 */
	private boolean addLinkFix(Node node, String sourceUrl, String newUrl) {
		if(null != m_currentItem.getInclude())
			return false;
		m_linkFixList.add(new LinkFix(m_currentItem, lineNumber(node), sourceUrl, newUrl));
		return true;
	}

	/** What to tell about a stale link in an included page, which is not repaired automatically. */
	private String includedFix() {
		ContentInclude include = m_currentItem.getInclude();
		return " - this page is included from " + (null == include ? "elsewhere" : include.getLocation())
			+ ", so change it there (" + m_currentItem.getFile() + ")";
	}

	private void checkMovedReference(Node node, String url, String path, String kind) {
		String sourceUrl = sourceUrl(node, url);
		String target = m_moveMap.getTarget(path);
		if(null != target) {
			String newUrl = moveURL(url, target);
			if(addLinkFix(node, sourceUrl, newUrl))
				m_errorList.add(new Message(m_currentItem, lineNumber(node), MsgType.Error,
					kind + " link to moved document: " + sourceUrl + " is now at " + newUrl + " (fixed in the source; review and commit it)"));
			else
				m_errorList.add(new Message(m_currentItem, lineNumber(node), MsgType.Error,
					kind + " link to moved document: " + sourceUrl + " is now at " + newUrl + includedFix()));
			return;
		}

		//-- Nothing recorded a move for it. Is there exactly one thing of that name in the site? Then that is where it went.
		String name = Content.nameOf(path);
		List<String> candidateList = m_content.findPathsByName(name);
		if(candidateList.size() == 1) {
			String newUrl = moveURL(url, candidateList.get(0));
			if(addLinkFix(node, sourceUrl, newUrl))
				m_errorList.add(new Message(m_currentItem, lineNumber(node), MsgType.Error,
					kind + " link to moved document: " + sourceUrl + " - the only '" + name + "' in the site is at " + newUrl + " (fixed in the source; check it and commit it)"));
			else
				m_errorList.add(new Message(m_currentItem, lineNumber(node), MsgType.Error,
					kind + " link to moved document: " + sourceUrl + " - the only '" + name + "' in the site is at " + newUrl + includedFix()));
			return;
		}

		//-- Several of them: which one was meant is anyone's guess, so only say where they are.
		String message = kind + " link to unknown document: " + sourceUrl;
		if(!candidateList.isEmpty()) {
			message += " - there is a '" + name + "' at " + String.join(", ", candidateList) + ", but that is ambiguous so nothing was changed";
		}
		m_errorList.add(new Message(m_currentItem, lineNumber(node), MsgType.Error, message));
	}

	/**
	 * The url the way it is actually written in the source file, which is not
	 * the one in the parsed document when it used a variable. An error has to
	 * name what the author wrote, and {@link SourceLinkFixer} has to be able
	 * to find it back in the file.
	 */
	private String sourceUrl(Node node, String url) {
		String source = m_sourceUrlMap.get(node);
		return null == source ? url : source;
	}

	/**
	 * Rewrite a url that addressed the old location into one addressing the
	 * new one, keeping the way the original was written: a url starting at the
	 * site root stays site-root relative, anything else becomes the shortest
	 * path from the page using it - which is the form the links around it in
	 * the source are written in.
	 */
	private String moveURL(String url, String target) {
		if(url.startsWith("/"))
			return "/" + target;
		String base = m_currentItem.getDirectoryPath();
		return Util.relativePath(base, target);
	}

	/**
	 * The 1-based line in the actual source file a node starts on, correcting
	 * for the front matter that was removed before parsing.
	 */
	private int lineNumber(Node node) {
		List<SourceSpan> spanList = node.getSourceSpans();
		if(spanList == null || spanList.isEmpty())
			return 0;
		return spanList.get(0).getLineIndex() + m_lineOffset + 1;
	}

	/**
	 * The links found pointing at documents that have moved, over all files
	 * scanned so far.
	 */
	@NonNull
	public List<LinkFix> getLinkFixList() {
		return m_linkFixList;
	}

	static void walkNode(Node node, Consumer<Node> nodeConsumer) {
		Node nd = node.getFirstChild();
		while(nd != null) {
			nodeConsumer.accept(nd);
			walkNode(nd, nodeConsumer);
			nd = nd.getNext();
		}
	}
}
