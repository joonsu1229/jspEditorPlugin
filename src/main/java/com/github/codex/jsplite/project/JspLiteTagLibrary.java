package com.github.codex.jsplite.project;

import com.github.codex.jsplite.project.JspLiteProjectFiles.Taglib;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** prefix 하나가 제공하는 태그와 함수. JSTL은 내장 목록, 나머지는 프로젝트의 .tld와 .tag 파일에서 읽는다. */
public final class JspLiteTagLibrary {
    private static final Pattern TAG = Pattern.compile("<tag(?:-file)?>(.*?)</tag(?:-file)?>", Pattern.DOTALL);
    private static final Pattern FUNCTION = Pattern.compile("<function>(.*?)</function>", Pattern.DOTALL);
    private static final Pattern ATTRIBUTE = Pattern.compile("<attribute>(.*?)</attribute>", Pattern.DOTALL);
    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern TAG_FILE_DIRECTIVE = Pattern.compile("<%@\\s*(tag|attribute)\\b(.*?)%>", Pattern.DOTALL);
    private static final Key<Parsed> PARSED = Key.create("jsp.lite.tld");

    // 이름:속성들. 첫 속성은 태그를 완성할 때 함께 넣는다. '*'는 본문이 있는 태그.
    private static final JspLiteTagLibrary CORE = builtIn(
            "out:value,default,escapeXml", "set:var,value,scope,target,property", "remove:var,scope", "catch*:var", "if*:test,var,scope",
            "choose*:", "when*:test", "otherwise*:", "forEach*:items,var,varStatus,begin,end,step", "forTokens*:items,delims,var,varStatus,begin,end,step",
            "import:url,var,scope,context,charEncoding", "url:value,var,scope,context", "param:name,value", "redirect:url,context");
    private static final JspLiteTagLibrary FMT = builtIn(
            "formatNumber:value,pattern,type,var,scope,groupingUsed,currencyCode,currencySymbol,minFractionDigits,maxFractionDigits,minIntegerDigits,maxIntegerDigits",
            "parseNumber:value,pattern,type,var,scope,integerOnly,parseLocale", "formatDate:value,pattern,type,dateStyle,timeStyle,timeZone,var,scope",
            "parseDate:value,pattern,type,dateStyle,timeStyle,timeZone,parseLocale,var,scope", "bundle*:basename,prefix", "setBundle:basename,var,scope",
            "message:key,bundle,var,scope", "param:value", "setLocale:value,variant,scope", "setTimeZone:value,var,scope", "timeZone*:value",
            "requestEncoding:value");
    private static final JspLiteTagLibrary JSP = builtIn(
            "include:page,flush", "forward:page", "param:name,value", "useBean:id,class,scope,type", "setProperty:name,property,value,param",
            "getProperty:name,property");
    private static final JspLiteTagLibrary FN = new JspLiteTagLibrary(Map.of(), List.of(
            "contains", "containsIgnoreCase", "endsWith", "escapeXml", "indexOf", "join", "length", "replace", "split", "startsWith",
            "substring", "substringAfter", "substringBefore", "toLowerCase", "toUpperCase", "trim"));
    private static final JspLiteTagLibrary EMPTY = new JspLiteTagLibrary(Map.of(), List.of());

    private final Map<String, Tag> tags;
    private final List<String> functions;

    private JspLiteTagLibrary(Map<String, Tag> tags, List<String> functions) {
        this.tags = tags;
        this.functions = functions;
    }

    public @NotNull Map<String, Tag> tags() {
        return tags;
    }

    public @NotNull List<String> functions() {
        return functions;
    }

    public static final class Tag {
        private final List<String> attributes;
        private final String mainAttribute;
        private final boolean hasBody;

        private Tag(List<String> attributes, String mainAttribute, boolean hasBody) {
            this.attributes = attributes;
            this.mainAttribute = mainAttribute;
            this.hasBody = hasBody;
        }

        public List<String> attributes() {
            return attributes;
        }

        /** 태그와 함께 넣을 속성. 없으면 빈 문자열. */
        public String mainAttribute() {
            return mainAttribute;
        }

        public boolean hasBody() {
            return hasBody;
        }
    }

    private static final class Parsed {
        private final long stamp;
        private final String uri;
        private final JspLiteTagLibrary library;

        private Parsed(long stamp, String uri, JspLiteTagLibrary library) {
            this.stamp = stamp;
            this.uri = uri;
            this.library = library;
        }
    }

    /** 파일에서 쓸 수 있는 prefix별 라이브러리. 선언하지 않은 c, fmt, fn도 기본 이름으로 제공한다. */
    public static @NotNull Map<String, JspLiteTagLibrary> visibleIn(@NotNull PsiFile file) {
        Map<String, JspLiteTagLibrary> result = new LinkedHashMap<>();
        result.put("jsp", JSP);
        boolean core = false;
        boolean fmt = false;
        boolean fn = false;
        for (Taglib taglib : JspLiteProjectFiles.taglibs(file)) {
            JspLiteTagLibrary library = standard(taglib.uri());
            core |= library == CORE;
            fmt |= library == FMT;
            fn |= library == FN;
            result.put(taglib.prefix(), library != null ? library : find(file, taglib));
        }
        if (!core) result.putIfAbsent("c", CORE);
        if (!fmt) result.putIfAbsent("fmt", FMT);
        if (!fn) result.putIfAbsent("fn", FN);
        return result;
    }

    private static @Nullable JspLiteTagLibrary standard(String uri) {
        // http://java.sun.com/jstl/core(1.0), http://java.sun.com/jsp/jstl/core, jakarta.tags.core
        if (!uri.startsWith("http://java.sun.com/") && !uri.startsWith("jakarta.tags.")) return null;
        if (uri.endsWith("core") || uri.endsWith("core_rt")) return CORE;
        if (uri.endsWith("fmt") || uri.endsWith("fmt_rt")) return FMT;
        return uri.endsWith("functions") ? FN : null;
    }

    private static JspLiteTagLibrary find(PsiFile file, Taglib taglib) {
        Project project = file.getProject();
        VirtualFile from = JspLiteProjectFiles.virtualFile(file);
        if (from == null) return EMPTY;
        if (!taglib.tagdir().isBlank()) {
            VirtualFile directory = JspLiteProjectFiles.resolve(project, from, taglib.tagdir());
            return directory == null ? EMPTY : fromTagFiles(directory);
        }
        if (taglib.uri().endsWith(".tld")) {
            VirtualFile tld = JspLiteProjectFiles.resolve(project, from, taglib.uri());
            if (tld != null && !tld.isDirectory()) return parsed(tld).library;
        }
        if (taglib.uri().isBlank() || DumbService.isDumb(project)) return EMPTY;
        for (VirtualFile tld : FilenameIndex.getAllFilesByExt(project, "tld", GlobalSearchScope.allScope(project))) {
            ProgressManager.checkCanceled();
            Parsed parsed = parsed(tld);
            if (taglib.uri().equals(parsed.uri)) return parsed.library;
        }
        return EMPTY;
    }

    private static JspLiteTagLibrary fromTagFiles(VirtualFile directory) {
        Map<String, Tag> tags = new LinkedHashMap<>();
        for (VirtualFile child : directory.getChildren()) {
            if (child.isDirectory() || !"tag".equals(child.getExtension()) && !"tagx".equals(child.getExtension())) continue;
            tags.putAll(parsed(child).library.tags);
        }
        return new JspLiteTagLibrary(tags, List.of());
    }

    private static Parsed parsed(VirtualFile file) {
        Parsed cached = file.getUserData(PARSED);
        long stamp = file.getModificationStamp();
        if (cached != null && cached.stamp == stamp) return cached;
        String text = JspLiteProjectFiles.textOf(file);
        Parsed parsed = "tld".equals(file.getExtension())
                ? parseTld(XML_COMMENT.matcher(text).replaceAll(""), stamp)
                : new Parsed(stamp, "", parseTagFile(file.getNameWithoutExtension(), text));
        file.putUserData(PARSED, parsed);
        return parsed;
    }

    private static Parsed parseTld(String text, long stamp) {
        Map<String, Tag> tags = new LinkedHashMap<>();
        Matcher tag = TAG.matcher(text);
        while (tag.find()) {
            String body = tag.group(1);
            Matcher attribute = ATTRIBUTE.matcher(body);
            List<String> attributes = new ArrayList<>();
            String main = "";
            while (attribute.find()) {
                String name = element(attribute.group(1), "name");
                attributes.add(name);
                String required = element(attribute.group(1), "required");
                if (main.isEmpty() && ("true".equals(required) || "yes".equals(required))) main = name;
            }
            String content = element(body, "body-content");
            if (content.isEmpty()) content = element(body, "bodycontent");
            tags.put(element(ATTRIBUTE.matcher(body).replaceAll(""), "name"), new Tag(attributes, main, !"empty".equalsIgnoreCase(content)));
        }
        List<String> functions = new ArrayList<>();
        Matcher function = FUNCTION.matcher(text);
        while (function.find()) functions.add(element(function.group(1), "name"));
        return new Parsed(stamp, element(text, "uri"), new JspLiteTagLibrary(tags, functions));
    }

    private static JspLiteTagLibrary parseTagFile(String name, String text) {
        List<String> attributes = new ArrayList<>();
        String main = "";
        boolean hasBody = true;
        Matcher directive = TAG_FILE_DIRECTIVE.matcher(text);
        while (directive.find()) {
            Map<String, String> values = JspLiteProjectFiles.attributes(directive.group(2));
            if ("tag".equals(directive.group(1))) {
                if ("empty".equals(values.get("body-content"))) hasBody = false;
            } else if (values.containsKey("name")) {
                attributes.add(values.get("name"));
                if (main.isEmpty() && "true".equals(values.get("required"))) main = values.get("name");
            }
        }
        return new JspLiteTagLibrary(Map.of(name, new Tag(attributes, main, hasBody)), List.of());
    }

    private static String element(String xml, String name) {
        int start = xml.indexOf("<" + name + ">");
        int end = xml.indexOf("</" + name + ">", Math.max(0, start));
        return start < 0 || end < 0 ? "" : xml.substring(start + name.length() + 2, end).trim();
    }

    private static JspLiteTagLibrary builtIn(String... definitions) {
        Map<String, Tag> tags = new LinkedHashMap<>();
        for (String definition : definitions) {
            int colon = definition.indexOf(':');
            String name = definition.substring(0, colon);
            boolean hasBody = name.endsWith("*");
            String list = definition.substring(colon + 1);
            List<String> attributes = list.isEmpty() ? List.of() : List.of(list.split(","));
            tags.put(hasBody ? name.substring(0, name.length() - 1) : name, new Tag(attributes, attributes.isEmpty() ? "" : attributes.get(0), hasBody));
        }
        return new JspLiteTagLibrary(tags, List.of());
    }
}
