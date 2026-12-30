package com.github.codex.jsplite.project;

import com.github.codex.jsplite.structure.JspLiteStructure;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.impl.LoadTextUtil;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectUtil;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JSP가 가리키는 다른 파일(include, script, taglib)을 찾는다. */
public final class JspLiteProjectFiles {
    private static final int MAX_INCLUDED_FILES = 50;
    private static final int MAX_INCLUDERS = 300;
    private static final Pattern INCLUDE = Pattern.compile(
            "<%@\\s*include\\b[^>]*?\\bfile\\s*=\\s*(['\"])(.*?)\\1"
                    + "|<jsp:(?:include|forward)\\b[^>]*?\\bpage\\s*=\\s*(['\"])(.*?)\\3"
    );
    private static final Pattern RESOURCE = Pattern.compile(
            "<script\\b[^>]*?\\bsrc\\s*=\\s*(['\"])(.*?)\\1|<link\\b[^>]*?\\bhref\\s*=\\s*(['\"])(.*?)\\3",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SET = Pattern.compile("<c:set\\b((?:[^>\"']++|\"[^\"]*\"|'[^']*')*+)");
    private static final Pattern DIRECTIVE = Pattern.compile("<%@\\s*(taglib|page)\\b(.*?)%>", Pattern.DOTALL);
    private static final Pattern ATTRIBUTE = Pattern.compile("([\\w:-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");
    private static final Pattern DYNAMIC_PART = Pattern.compile("[$#]\\{[^}]*}|<%.*?%>|<c:url\\b.*?/>", Pattern.DOTALL);
    private static final Key<IncludePaths> INCLUDE_PATHS = Key.create("jsp.lite.include.paths");
    private static final Pattern PAGE = Pattern.compile("\\.(?:jspf?|jspx|html?|tagx?)$", Pattern.CASE_INSENSITIVE);
    private static final Key<Functions> FUNCTIONS = Key.create("jsp.lite.functions");
    private static final Key<Facts> FACTS = Key.create("jsp.lite.facts");

    private JspLiteProjectFiles() {
    }

    /** 파일 한 개에서 뽑은 연결 정보. */
    public static final class Facts {
        private final long stamp;
        private final List<Link> includes = new ArrayList<>();
        private final List<Link> resources = new ArrayList<>();
        private final List<Taglib> taglibs = new ArrayList<>();
        private final List<String> imports = new ArrayList<>();
        /** c:set으로 정한 고정 값. */
        private final Map<String, String> variables = new LinkedHashMap<>();

        private Facts(long stamp) {
            this.stamp = stamp;
        }

        public List<Link> includes() {
            return includes;
        }

        public List<Link> resources() {
            return resources;
        }
    }

    /** 경로와 그 값이 놓인 위치. */
    public static final class Link {
        private final String path;
        private final int start;
        private final int end;

        private Link(String path, int start, int end) {
            this.path = path;
            this.start = start;
            this.end = end;
        }

        public String path() {
            return path;
        }

        public TextRange range() {
            return TextRange.create(start, end);
        }

        public boolean contains(int offset) {
            return offset >= start && offset <= end;
        }

        /** 경로 일부가 실행 시점에 정해지는지. */
        public boolean dynamic() {
            return DYNAMIC_PART.matcher(path).find();
        }
    }

    public static final class Taglib {
        private final String prefix;
        private final String uri;
        private final String tagdir;

        private Taglib(String prefix, String uri, String tagdir) {
            this.prefix = prefix;
            this.uri = uri;
            this.tagdir = tagdir;
        }

        public String prefix() {
            return prefix;
        }

        public String uri() {
            return uri;
        }

        public String tagdir() {
            return tagdir;
        }
    }

    public static @NotNull Facts factsOf(@NotNull PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () ->
                CachedValueProvider.Result.create(parse(JspLiteStructure.of(file).textWithoutComments(), 0), file));
    }

    private static @NotNull Facts factsOf(@NotNull VirtualFile file) {
        Document document = FileDocumentManager.getInstance().getCachedDocument(file);
        long stamp = document != null ? document.getModificationStamp() : file.getModificationStamp();
        Facts cached = file.getUserData(FACTS);
        if (cached != null && cached.stamp == stamp) return cached;
        Facts facts = parse(JspLiteStructure.of(textOf(file)).textWithoutComments(), stamp);
        file.putUserData(FACTS, facts);
        return facts;
    }

    private static Facts parse(String text, long stamp) {
        Facts facts = new Facts(stamp);
        collectLinks(INCLUDE, text, facts.includes);
        collectLinks(RESOURCE, text, facts.resources);
        Matcher set = SET.matcher(text);
        while (set.find()) {
            Map<String, String> attributes = attributes(set.group(1));
            if (attributes.containsKey("var") && attributes.containsKey("value")) facts.variables.put(attributes.get("var"), attributes.get("value"));
        }
        Matcher directive = DIRECTIVE.matcher(text);
        while (directive.find()) {
            Map<String, String> attributes = attributes(directive.group(2));
            if ("taglib".equals(directive.group(1))) {
                String prefix = attributes.getOrDefault("prefix", "");
                if (!prefix.isBlank()) {
                    facts.taglibs.add(new Taglib(prefix, attributes.getOrDefault("uri", ""), attributes.getOrDefault("tagdir", "")));
                }
            } else {
                for (String name : attributes.getOrDefault("import", "").split("[,;]")) {
                    if (!name.isBlank()) facts.imports.add(name.trim());
                }
            }
        }
        return facts;
    }

    private static void collectLinks(Pattern pattern, String text, List<Link> links) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int group = matcher.group(2) != null ? 2 : 4;
            links.add(new Link(matcher.group(group), matcher.start(group), matcher.end(group)));
        }
    }

    public static @NotNull Map<String, String> attributes(@NotNull String text) {
        Map<String, String> attributes = new LinkedHashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(text);
        while (matcher.find()) {
            // page 지시어의 import는 여러 번 쓸 수 있다.
            attributes.merge(matcher.group(1), matcher.group(2) != null ? matcher.group(2) : matcher.group(3), (a, b) -> a + "," + b);
        }
        return attributes;
    }

    /** include를 따라가며 모은 파일들. 자기 자신은 빠진다. */
    public static @NotNull List<VirtualFile> includedFiles(@NotNull PsiFile file) {
        VirtualFile root = virtualFile(file);
        if (root == null) return List.of();
        Project project = file.getProject();
        Set<VirtualFile> visited = new LinkedHashSet<>();
        visited.add(root);
        Deque<VirtualFile> queue = new ArrayDeque<>();
        addIncludes(project, root, factsOf(file), visited, queue);
        while (!queue.isEmpty() && visited.size() <= MAX_INCLUDED_FILES) {
            ProgressManager.checkCanceled();
            VirtualFile next = queue.poll();
            addIncludes(project, next, factsOf(next), visited, queue);
        }
        visited.remove(root);
        return new ArrayList<>(visited);
    }

    /**
     * 이 파일의 함수가 보이는 범위: include한 파일, 이 파일을 include하는 화면, 그 화면이 함께 include한 파일.
     * scripts가 true면 그 파일들이 불러오는 JS도 포함한다.
     */
    public static @NotNull Set<VirtualFile> relatedFiles(@NotNull PsiFile file, boolean scripts) {
        Set<VirtualFile> result = new LinkedHashSet<>(includedFiles(file));
        VirtualFile root = virtualFile(file);
        if (root == null) return result;
        Project project = file.getProject();
        Deque<VirtualFile> queue = new ArrayDeque<>();
        queue.add(root);
        Set<VirtualFile> includers = new LinkedHashSet<>();
        while (!queue.isEmpty() && includers.size() < MAX_INCLUDERS) {
            for (VirtualFile includer : directIncluders(project, queue.poll())) {
                if (!includer.equals(root) && includers.add(includer)) queue.add(includer);
            }
        }
        result.addAll(includers);
        for (VirtualFile includer : includers) {
            ProgressManager.checkCanceled();
            for (String path : includePaths(includer)) {
                VirtualFile sibling = resolve(project, includer, path);
                if (sibling != null && !sibling.isDirectory()) result.add(sibling);
            }
        }
        if (scripts) {
            Set<VirtualFile> linked = linkedScripts(file);
            for (VirtualFile page : result) {
                ProgressManager.checkCanceled();
                collectScripts(project, page, factsOf(page), linked);
            }
            result.addAll(linked);
        }
        return result;
    }

    private static List<VirtualFile> directIncluders(Project project, VirtualFile target) {
        List<VirtualFile> result = new ArrayList<>();
        if (DumbService.isDumb(project)) return result;
        for (String extension : List.of("jsp", "jspf")) {
            for (VirtualFile candidate : FilenameIndex.getAllFilesByExt(project, extension, GlobalSearchScope.projectScope(project))) {
                ProgressManager.checkCanceled();
                for (String path : includePaths(candidate)) {
                    if (path.contains(target.getName()) && target.equals(resolve(project, candidate, path))) {
                        result.add(candidate);
                        break;
                    }
                }
            }
        }
        return result;
    }

    /** 프로젝트의 모든 JSP에 대해 부르므로 렉싱 없이 경로만 뽑아 캐시한다. */
    private static List<String> includePaths(VirtualFile file) {
        Document document = FileDocumentManager.getInstance().getCachedDocument(file);
        long stamp = document != null ? document.getModificationStamp() : file.getModificationStamp();
        IncludePaths cached = file.getUserData(INCLUDE_PATHS);
        if (cached != null && cached.stamp == stamp) return cached.paths;
        List<Link> links = new ArrayList<>();
        collectLinks(INCLUDE, textOf(file), links);
        List<String> paths = new ArrayList<>();
        for (Link link : links) if (!link.dynamic()) paths.add(link.path);
        file.putUserData(INCLUDE_PATHS, new IncludePaths(stamp, paths));
        return paths;
    }

    private static final class IncludePaths {
        private final long stamp;
        private final List<String> paths;

        private IncludePaths(long stamp, List<String> paths) {
            this.stamp = stamp;
            this.paths = paths;
        }
    }

    private static void addIncludes(Project project, VirtualFile from, Facts facts, Set<VirtualFile> visited, Deque<VirtualFile> queue) {
        for (Link include : facts.includes) {
            if (include.dynamic()) continue;
            VirtualFile target = resolve(project, from, include.path);
            if (target != null && !target.isDirectory() && visited.add(target)) queue.add(target);
        }
    }

    /** 현재 파일과 include된 파일(공통 taglibs.jsp 등)에 선언된 taglib. */
    public static @NotNull Collection<Taglib> taglibs(@NotNull PsiFile file) {
        Map<String, Taglib> result = new LinkedHashMap<>();
        for (Taglib taglib : factsOf(file).taglibs) result.putIfAbsent(taglib.prefix, taglib);
        for (VirtualFile included : includedFiles(file)) {
            for (Taglib taglib : factsOf(included).taglibs) result.putIfAbsent(taglib.prefix, taglib);
        }
        return result.values();
    }

    public static @NotNull Set<String> imports(@NotNull PsiFile file) {
        Set<String> result = new LinkedHashSet<>(factsOf(file).imports);
        for (VirtualFile included : includedFiles(file)) result.addAll(factsOf(included).imports);
        return result;
    }

    /** 현재 파일과 include된 파일에서 c:set으로 정한 값. */
    public static @NotNull Map<String, String> variables(@NotNull PsiFile file) {
        Map<String, String> result = new LinkedHashMap<>(factsOf(file).variables);
        for (VirtualFile included : includedFiles(file)) factsOf(included).variables.forEach(result::putIfAbsent);
        return result;
    }

    /** 이 파일을 include하는 화면까지 포함한 c:set 값. 프로젝트를 훑으므로 이동할 때만 쓴다. */
    public static @NotNull Map<String, String> relatedVariables(@NotNull PsiFile file) {
        Map<String, String> result = variables(file);
        for (VirtualFile related : relatedFiles(file, false)) factsOf(related).variables.forEach(result::putIfAbsent);
        return result;
    }

    /** 현재 파일과 include된 파일이 불러오는 .css 파일. */
    public static @NotNull Set<VirtualFile> linkedStyles(@NotNull PsiFile file) {
        Set<VirtualFile> result = new LinkedHashSet<>();
        VirtualFile root = virtualFile(file);
        if (root == null) return result;
        collectResources(file.getProject(), root, factsOf(file), ".css", result);
        for (VirtualFile included : includedFiles(file)) collectResources(file.getProject(), included, factsOf(included), ".css", result);
        return result;
    }

    /** 정적인 JSP/HTML 경로인데 프로젝트 어디에도 없는지. 확실하지 않으면 false. */
    public static boolean isMissingPage(@NotNull Project project, @NotNull VirtualFile from, @NotNull String path) {
        String normalized = stripQuery(path.trim().replace('\\', '/'));
        if (!PAGE.matcher(normalized).find() || DumbService.isDumb(project) || resolve(project, from, normalized) != null) return false;
        if (normalized.startsWith("/") && webRoots(from).isEmpty()) return false;
        // 다른 모듈의 웹 루트에 있으면 배포할 때 합쳐질 수 있다.
        String suffix = "/" + stripLeadingSlashes(normalized);
        for (VirtualFile file : FilenameIndex.getVirtualFilesByName(suffix.substring(suffix.lastIndexOf('/') + 1), GlobalSearchScope.projectScope(project))) {
            if (file.getPath().endsWith(suffix)) return false;
        }
        return true;
    }

    /** 스크립트 파일의 함수 목록. 파일이 바뀌기 전까지 다시 계산하지 않는다. */
    public static @NotNull List<JspLiteStructure.Function> functionsOf(@NotNull VirtualFile file) {
        Document document = FileDocumentManager.getInstance().getCachedDocument(file);
        long stamp = document != null ? document.getModificationStamp() : file.getModificationStamp();
        Functions cached = file.getUserData(FUNCTIONS);
        if (cached != null && cached.stamp == stamp) return cached.functions;
        String text = textOf(file);
        List<JspLiteStructure.Function> functions = (file.getName().endsWith(".js") ? JspLiteStructure.ofScript(text) : JspLiteStructure.of(text)).functions();
        file.putUserData(FUNCTIONS, new Functions(stamp, functions));
        return functions;
    }

    private static final class Functions {
        private final long stamp;
        private final List<JspLiteStructure.Function> functions;

        private Functions(long stamp, List<JspLiteStructure.Function> functions) {
            this.stamp = stamp;
            this.functions = functions;
        }
    }

    /** 현재 파일과 include된 파일이 불러오는 .js 파일. */
    public static @NotNull Set<VirtualFile> linkedScripts(@NotNull PsiFile file) {
        Set<VirtualFile> result = new LinkedHashSet<>();
        VirtualFile root = virtualFile(file);
        if (root == null) return result;
        collectScripts(file.getProject(), root, factsOf(file), result);
        for (VirtualFile included : includedFiles(file)) collectScripts(file.getProject(), included, factsOf(included), result);
        return result;
    }

    private static void collectScripts(Project project, VirtualFile from, Facts facts, Set<VirtualFile> result) {
        collectResources(project, from, facts, ".js", result);
    }

    private static void collectResources(Project project, VirtualFile from, Facts facts, String extension, Set<VirtualFile> result) {
        for (Link link : facts.resources) {
            VirtualFile target = resolveResource(project, from, link.path);
            if (target != null && target.getName().endsWith(extension)) result.add(target);
        }
    }

    /** ${ctx}/js/a.js 처럼 앞부분이 동적인 경로는 그 부분을 떼고 웹 루트에서 찾는다. */
    public static @Nullable VirtualFile resolveResource(@NotNull Project project, @NotNull VirtualFile from, @NotNull String path) {
        String lower = path.trim().toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("//")) return null;
        String normalized = staticPart(path);
        if (normalized.isBlank()) return null;
        VirtualFile target = resolve(project, from, normalized);
        if (target == null && normalized.startsWith("/")) {
            // 컨텍스트 경로가 문자열로 박혀 있으면(/app/js/a.js) 첫 폴더를 떼고 다시 찾는다.
            int second = normalized.indexOf('/', 1);
            if (second > 0) target = resolve(project, from, normalized.substring(second));
        }
        if (target == null && !DumbService.isDumb(project)) {
            // 웹 루트 폴더 이름이 다르거나 다른 모듈에 있는 파일
            String suffix = "/" + stripLeadingSlashes(stripQuery(normalized));
            String name = suffix.substring(suffix.lastIndexOf('/') + 1);
            for (VirtualFile file : FilenameIndex.getVirtualFilesByName(name, GlobalSearchScope.projectScope(project))) {
                if (file.getPath().endsWith(suffix)) return file;
            }
        }
        return target == null || target.isDirectory() ? null : target;
    }

    public static @NotNull String staticPart(@NotNull String path) {
        return DYNAMIC_PART.matcher(path).replaceAll("").trim();
    }

    /** 상대 경로는 현재 파일, "/"로 시작하면 웹 루트 기준. 없으면 프로젝트 루트에서 찾는다. */
    public static @Nullable VirtualFile resolve(@NotNull Project project, @NotNull VirtualFile from, @NotNull String path) {
        String normalized = stripQuery(path.trim().replace('\\', '/'));
        if (normalized.isBlank()) return null;
        String relative = stripLeadingSlashes(normalized);
        if (normalized.startsWith("/")) {
            for (VirtualFile root : webRoots(from)) {
                VirtualFile target = root.findFileByRelativePath(relative);
                if (target != null) return target;
            }
        } else if (from.getParent() != null) {
            VirtualFile target = from.getParent().findFileByRelativePath(normalized);
            if (target != null) return target;
        }
        VirtualFile projectDir = ProjectUtil.guessProjectDir(project);
        return projectDir == null ? null : projectDir.findFileByRelativePath(relative);
    }

    public static @NotNull List<VirtualFile> webRoots(@NotNull VirtualFile from) {
        List<VirtualFile> roots = new ArrayList<>();
        for (VirtualFile cursor = from.getParent(); cursor != null; cursor = cursor.getParent()) {
            String name = cursor.getName();
            if ("webapp".equals(name) || "WebContent".equals(name) || "web".equals(name)) roots.add(cursor);
        }
        return roots;
    }

    public static @Nullable VirtualFile virtualFile(@NotNull PsiFile file) {
        return file.getOriginalFile().getVirtualFile();
    }

    /** PSI를 만들지 않고 텍스트만 읽는다. 열려 있는 파일은 저장 전 내용을 쓴다. */
    public static @NotNull String textOf(@NotNull VirtualFile file) {
        Document document = FileDocumentManager.getInstance().getCachedDocument(file);
        return document != null ? document.getText() : LoadTextUtil.loadText(file).toString();
    }

    private static String stripQuery(String path) {
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        int hash = path.indexOf('#');
        return hash >= 0 ? path.substring(0, hash) : path;
    }

    private static String stripLeadingSlashes(String path) {
        int start = 0;
        while (start < path.length() && path.charAt(start) == '/') start++;
        return path.substring(start);
    }
}
