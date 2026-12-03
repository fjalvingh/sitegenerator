package to.etc.sigeto;

import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * A content directory whose pages live somewhere else. Such a directory holds
 * nothing but an {@link #FILENAME} file naming where its content is: a local
 * directory, or a directory inside a git repository. That directory is then
 * scanned as if it were the content directory itself, so its pages take the
 * place - and the urls - of the directory holding the include file.
 *
 * <p>The include file holds one location; empty lines and lines starting with
 * '#' are ignored. A location is either</p>
 * <ul>
 *	<li>a local directory: absolute, starting with "~/", or relative to the
 *		directory holding the include file;</li>
 *	<li>a git repository plus the path of the directory inside it, like
 *		"git@github.com:owner/repo/docs" or "https://github.com/owner/repo/docs".
 *		The first two path segments are the repository; to say where the
 *		repository ends explicitly, separate it from the directory with "//",
 *		as in "git@host:group/sub/repo.git//docs". A "#ref" at the end selects
 *		a branch or tag instead of the repository's default branch.</li>
 * </ul>
 *
 * <p>Repositories are cloned into a cache directory ($XDG_CACHE_HOME/sigeto/includes,
 * by default ~/.cache/sigeto/includes) and brought up to date once every build.
 * A full clone is made, not a shallow one, because the created and modified
 * dates of a page are taken from its git history. When the update fails (no
 * network) the cached copy is used with a warning.</p>
 *
 * <p>Includes do not nest: an included tree cannot itself contain an include file.</p>
 */
final class ContentInclude {
	static public final String FILENAME = "include.txt";

	private static final long GIT_TIMEOUT_SECONDS = 600;

	/** The include file itself. */
	@NonNull
	private final File m_includeFile;

	/** The location as written in the include file. */
	@NonNull
	private final String m_location;

	/** The directory the content comes from. */
	@NonNull
	private final File m_directory;

	private ContentInclude(@NonNull File includeFile, @NonNull String location, @NonNull File directory) {
		m_includeFile = includeFile;
		m_location = location;
		m_directory = directory;
	}

	@NonNull
	public File getIncludeFile() {
		return m_includeFile;
	}

	/** The location as written in the include file. */
	@NonNull
	public String getLocation() {
		return m_location;
	}

	/** The directory the content is scanned from. */
	@NonNull
	public File getDirectory() {
		return m_directory;
	}

	@Override public String toString() {
		return m_location;
	}

	/**
	 * Resolves the include files of one build. Every repository is updated at
	 * most once per build, however many includes use it.
	 */
	static final class Resolver {
		/** The repositories already brought up to date in this build, by their cache directory. */
		private final Map<File, Boolean> m_updatedMap = new HashMap<>();

		@NonNull
		ContentInclude resolve(@NonNull File includeFile) {
			String location = readLocation(includeFile);
			File directory = isGitLocation(location)
				? resolveGit(includeFile, location)
				: resolveLocal(includeFile, location);
			if(!directory.isDirectory())
				throw new MessageException(includeFile + ": " + location + " is not a directory");
			if(!new File(directory, "index.md").isFile() && !new File(directory, "index.mdown").isFile())
				throw new MessageException(includeFile + ": " + location + " has no index.md");
			return new ContentInclude(includeFile, location, directory);
		}

		@NonNull
		private static String readLocation(@NonNull File includeFile) {
			String text;
			try {
				text = Files.readString(includeFile.toPath(), StandardCharsets.UTF_8);
			} catch(IOException x) {
				throw new MessageException(includeFile + ": cannot read: " + x);
			}
			String location = null;
			for(String line : text.split("\\R")) {
				line = line.trim();
				if(line.isEmpty() || line.startsWith("#"))
					continue;
				if(null != location)
					throw new MessageException(includeFile + ": holds more than one location; an include file names exactly one");
				location = line;
			}
			if(null == location)
				throw new MessageException(includeFile + ": names no location to include");
			return location;
		}

		private static boolean isGitLocation(@NonNull String location) {
			return location.startsWith("git@")
				|| location.startsWith("file://")
				|| location.startsWith("ssh://")
				|| location.startsWith("git://")
				|| location.startsWith("http://")
				|| location.startsWith("https://");
		}

		@NonNull
		private static File resolveLocal(@NonNull File includeFile, @NonNull String location) {
			File file;
			if(location.equals("~")) {
				file = new File(System.getProperty("user.home"));
			} else if(location.startsWith("~/")) {
				file = new File(System.getProperty("user.home"), location.substring(2));
			} else {
				file = new File(location);
				if(!file.isAbsolute())
					file = new File(includeFile.getAbsoluteFile().getParentFile(), location);
			}
			try {
				return file.getCanonicalFile();
			} catch(IOException x) {
				return file.getAbsoluteFile();
			}
		}

		/*----------------------------------------------------------------------*/
		/*	CODING:	Git repositories										*/
		/*----------------------------------------------------------------------*/

		@NonNull
		private File resolveGit(@NonNull File includeFile, @NonNull String location) {
			GitLocation gl = GitLocation.parse(includeFile, location);
			File cacheDir = new File(cacheRoot(), gl.cacheName());
			if(!m_updatedMap.containsKey(cacheDir)) {
				update(includeFile, gl, cacheDir);
				m_updatedMap.put(cacheDir, Boolean.TRUE);
			}
			return gl.getPath().isEmpty() ? cacheDir : new File(cacheDir, gl.getPath());
		}

		@NonNull
		private static File cacheRoot() {
			String xdg = System.getenv("XDG_CACHE_HOME");
			File base = null == xdg || xdg.isBlank()
				? new File(System.getProperty("user.home"), ".cache")
				: new File(xdg);
			return new File(base, "sigeto/includes");
		}

		private static void update(@NonNull File includeFile, @NonNull GitLocation gl, @NonNull File cacheDir) {
			if(!new File(cacheDir, ".git").isDirectory()) {
				System.out.println("include: cloning " + gl.getRepository() + " into " + cacheDir);
				Util.deleteDir(cacheDir);
				File parent = cacheDir.getParentFile();
				parent.mkdirs();
				List<String> args = new ArrayList<>(List.of("clone", "--quiet"));
				if(null != gl.getRef()) {
					args.add("--branch");
					args.add(gl.getRef());
				}
				args.add(gl.getRepository());
				args.add(cacheDir.getName());
				String error = runGit(parent, args.toArray(new String[0]));
				if(null != error)
					throw new MessageException(includeFile + ": cannot clone " + gl.getRepository() + ": " + error);
				return;
			}

			//-- Bring the cached clone up to date with whatever the remote has now
			System.out.println("include: updating " + gl.getRepository());
			String ref = gl.getRef() == null ? "HEAD" : gl.getRef();
			String error = runGit(cacheDir, "fetch", "--quiet", "--tags", "--force", "origin", ref);
			if(null == error)
				error = runGit(cacheDir, "reset", "--quiet", "--hard", "FETCH_HEAD");
			if(null != error) {
				System.err.println("Warning " + includeFile + ": cannot update " + gl.getRepository() + ", using the cached copy in " + cacheDir + ": " + error);
			}
		}

		/**
		 * Run git in the directory; returns null when it worked, else what it
		 * had to say about failing.
		 */
		@Nullable
		private static String runGit(@NonNull File directory, @NonNull String... arguments) {
			List<String> command = new ArrayList<>();
			command.add("git");
			Collections.addAll(command, arguments);
			try {
				Process process = new ProcessBuilder(command)
					.directory(directory)
					.redirectErrorStream(true)
					.redirectInput(ProcessBuilder.Redirect.INHERIT)		// Allow ssh to ask for a passphrase
					.start();
				String output = readFully(process.getInputStream());
				if(!process.waitFor(GIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
					process.destroyForcibly();
					return "git " + String.join(" ", arguments) + " timed out";
				}
				if(process.exitValue() != 0) {
					output = output.trim();
					return output.isEmpty() ? "git exited with code " + process.exitValue() : output;
				}
				return null;
			} catch(IOException x) {
				return "cannot run git: " + x.getMessage();
			} catch(InterruptedException x) {
				Thread.currentThread().interrupt();
				return "interrupted";
			}
		}

		@NonNull
		private static String readFully(@NonNull InputStream is) throws IOException {
			try(InputStream in = is) {
				ByteArrayOutputStream bos = new ByteArrayOutputStream(8192);
				in.transferTo(bos);
				return bos.toString(StandardCharsets.UTF_8);
			}
		}
	}

	/**
	 * A git location split into the repository url, the directory inside it and
	 * the optional ref.
	 */
	static final class GitLocation {
		@NonNull
		private final String m_repository;

		@NonNull
		private final String m_path;

		@Nullable
		private final String m_ref;

		/** The host plus the repository path, used to name the cache directory. */
		@NonNull
		private final String m_hostAndRepo;

		private GitLocation(@NonNull String repository, @NonNull String path, @Nullable String ref, @NonNull String hostAndRepo) {
			m_repository = repository;
			m_path = path;
			m_ref = ref;
			m_hostAndRepo = hostAndRepo;
		}

		@NonNull
		static GitLocation parse(@NonNull File includeFile, @NonNull String location) {
			String rest = location;
			String ref = null;
			int hash = rest.lastIndexOf('#');
			if(hash >= 0) {
				ref = rest.substring(hash + 1).trim();
				rest = rest.substring(0, hash);
				if(ref.isEmpty())
					ref = null;
			}

			//-- Split into the "scheme+host" part and the path on the server
			String prefix;
			String serverPath;
			String host;
			int schemeEnd = rest.indexOf("://");
			if(schemeEnd >= 0) {
				int slash = rest.indexOf('/', schemeEnd + 3);
				if(slash < 0)
					throw new MessageException(includeFile + ": " + location + " names no repository");
				prefix = rest.substring(0, slash + 1);
				host = rest.substring(schemeEnd + 3, slash);
				serverPath = rest.substring(slash + 1);
			} else {
				int colon = rest.indexOf(':');				// scp-like: git@host:path
				if(colon < 0)
					throw new MessageException(includeFile + ": " + location + " is not a git location");
				prefix = rest.substring(0, colon + 1);
				host = rest.substring(0, colon);
				serverPath = rest.substring(colon + 1);
			}
			int at = host.lastIndexOf('@');
			if(at >= 0)
				host = host.substring(at + 1);

			//-- Where does the repository end?
			String repoPath;
			String path;
			int dbl = serverPath.indexOf("//");
			if(dbl >= 0) {
				repoPath = serverPath.substring(0, dbl);
				path = serverPath.substring(dbl + 2);
			} else {
				String[] segments = serverPath.split("/", 3);
				if(segments.length < 2 || segments[0].isEmpty() || segments[1].isEmpty())
					throw new MessageException(includeFile + ": " + location + " does not hold owner/repository; use \"//\" to separate the repository from the directory inside it");
				repoPath = segments[0] + "/" + segments[1];
				path = segments.length > 2 ? segments[2] : "";
			}
			path = trimSlashes(path);
			repoPath = trimSlashes(repoPath);
			if(repoPath.isEmpty())
				throw new MessageException(includeFile + ": " + location + " names no repository");
			for(String segment : (repoPath + "/" + path).split("/")) {
				if(segment.equals(".."))
					throw new MessageException(includeFile + ": " + location + ": '..' is not allowed in a git location");
			}

			String name = repoPath.endsWith(".git") ? repoPath.substring(0, repoPath.length() - 4) : repoPath;
			return new GitLocation(prefix + repoPath, path, ref, host + "/" + name);
		}

		@NonNull
		private static String trimSlashes(@NonNull String s) {
			int start = 0;
			int end = s.length();
			while(start < end && s.charAt(start) == '/')
				start++;
			while(end > start && s.charAt(end - 1) == '/')
				end--;
			return s.substring(start, end);
		}

		/**
		 * The cache directory, relative to the cache root. Each ref gets its own
		 * clone so that two includes of different branches do not fight.
		 */
		@NonNull
		String cacheName() {
			String name = m_hostAndRepo.replaceAll("[^A-Za-z0-9._/-]", "_");
			String ref = m_ref;
			if(null != ref)
				name += "@" + ref.replaceAll("[^A-Za-z0-9._-]", "_");
			return name;
		}

		@NonNull
		String getRepository() {
			return m_repository;
		}

		@NonNull
		String getPath() {
			return m_path;
		}

		@Nullable
		String getRef() {
			return m_ref;
		}
	}
}
