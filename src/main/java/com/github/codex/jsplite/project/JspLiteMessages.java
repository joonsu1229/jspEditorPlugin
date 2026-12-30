package com.github.codex.jsplite.project;

import com.github.codex.jsplite.structure.JspLiteStructure;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** spring:message, fmt:message 같은 태그의 메시지 키를 .properties 파일에서 찾는다. */
public final class JspLiteMessages {
    private static final Pattern MESSAGE_TAG = Pattern.compile("<[\\w-]+:message\\b((?:[^>\"']++|\"[^\"]*\"|'[^']*')*+)");
    private static final Pattern ATTRIBUTE = Pattern.compile("(?<![\\w.-])(code|key|pre|text)\\s*=\\s*([\"'])(.*?)\\2");
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{\\s*(\\w+)\\s*}");
    private static final Key<Bundle> BUNDLE = Key.create("jsp.lite.message.bundle");

    private JspLiteMessages() {
    }

    /** 메시지 태그에 적힌 키 하나. */
    public static final class Use {
        private final TextRange range;
        private final List<String> keys;
        private final boolean hasDefault;

        private Use(TextRange range, List<String> keys, boolean hasDefault) {
            this.range = range;
            this.keys = keys;
            this.hasDefault = hasDefault;
        }

        public TextRange range() {
            return range;
        }

        /** 실제 키 후보. 앞부분을 실행 시점에만 알 수 있으면 비어 있다. */
        public List<String> keys() {
            return keys;
        }

        /** 키가 없을 때 보여줄 text 속성이 있는지. */
        public boolean hasDefault() {
            return hasDefault;
        }
    }

    public static final class Location {
        private final VirtualFile file;
        private final int offset;

        private Location(VirtualFile file, int offset) {
            this.file = file;
            this.offset = offset;
        }

        public VirtualFile file() {
            return file;
        }

        public int offset() {
            return offset;
        }
    }

    private static final class Bundle {
        private final long stamp;
        private final Map<String, Integer> offsets = new HashMap<>();
        private final Set<String> groups = new HashSet<>();

        private Bundle(long stamp) {
            this.stamp = stamp;
        }
    }

    /** variables는 pre="${prefix}"에 쓰인 c:set 변수의 값. */
    public static @NotNull List<Use> uses(@NotNull PsiFile file, @NotNull Map<String, String> variables) {
        String text = JspLiteStructure.of(file).textWithoutComments();
        List<Use> result = new ArrayList<>();
        if (!text.contains(":message")) return result;
        Matcher tag = MESSAGE_TAG.matcher(text);
        while (tag.find()) {
            Matcher attribute = ATTRIBUTE.matcher(text).region(tag.start(1), tag.end(1));
            TextRange range = null;
            String key = "";
            String prefix = "";
            boolean hasDefault = false;
            while (attribute.find()) {
                String name = attribute.group(1);
                if ("pre".equals(name)) {
                    prefix = attribute.group(3);
                } else if ("text".equals(name)) {
                    hasDefault = true;
                } else {
                    key = attribute.group(3);
                    range = TextRange.create(attribute.start(3), attribute.end(3));
                }
            }
            if (range == null || range.isEmpty()) continue;
            result.add(new Use(range, keys(prefix, key, variables), hasDefault));
        }
        return result;
    }

    private static List<String> keys(String prefix, String key, Map<String, String> variables) {
        Matcher variable = VARIABLE.matcher(prefix);
        if (variable.matches()) prefix = variables.getOrDefault(variable.group(1), prefix);
        if (isDynamic(prefix) || isDynamic(key)) return List.of();
        if (prefix.isBlank()) return List.of(key);
        return List.of(prefix + "." + key, prefix + key);
    }

    private static boolean isDynamic(String value) {
        return value.contains("${") || value.contains("#{") || value.contains("<") || value.contains("\"") || value.contains("'");
    }

    public static @NotNull List<Location> find(@NotNull Project project, @NotNull List<String> keys) {
        List<Location> result = new ArrayList<>();
        for (VirtualFile file : propertyFiles(project)) {
            Bundle bundle = bundle(file);
            for (String key : keys) {
                Integer offset = bundle.offsets.get(key);
                if (offset != null) result.add(new Location(file, offset));
            }
        }
        return result;
    }

    /**
     * 같은 묶음(마지막 점 앞이 같은 키)은 있는데 이 키만 없을 때만 true.
     * 메시지를 DB나 다른 모듈에 두는 프로젝트에서 모든 키가 경고로 뜨지 않게 한다.
     */
    public static boolean isMissing(@NotNull Collection<VirtualFile> propertyFiles, @NotNull List<String> keys) {
        boolean groupFound = false;
        for (VirtualFile file : propertyFiles) {
            Bundle bundle = bundle(file);
            for (String key : keys) {
                if (bundle.offsets.containsKey(key)) return false;
                int dot = key.lastIndexOf('.');
                groupFound |= dot > 0 && bundle.groups.contains(key.substring(0, dot));
            }
        }
        return groupFound;
    }

    public static @NotNull Collection<VirtualFile> propertyFiles(@NotNull Project project) {
        if (DumbService.isDumb(project)) return List.of();
        return FilenameIndex.getAllFilesByExt(project, "properties", GlobalSearchScope.projectScope(project));
    }

    private static Bundle bundle(VirtualFile file) {
        ProgressManager.checkCanceled();
        Document document = FileDocumentManager.getInstance().getCachedDocument(file);
        long stamp = document != null ? document.getModificationStamp() : file.getModificationStamp();
        Bundle cached = file.getUserData(BUNDLE);
        if (cached != null && cached.stamp == stamp) return cached;
        Bundle bundle = new Bundle(stamp);
        parse(JspLiteProjectFiles.textOf(file), bundle);
        file.putUserData(BUNDLE, bundle);
        return bundle;
    }

    private static void parse(String text, Bundle bundle) {
        int lineStart = 0;
        boolean continued = false;
        while (lineStart < text.length()) {
            int lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd < 0) lineEnd = text.length();
            int start = lineStart;
            while (start < lineEnd && Character.isWhitespace(text.charAt(start))) start++;
            boolean comment = !continued && start < lineEnd && (text.charAt(start) == '#' || text.charAt(start) == '!');
            if (!continued && !comment && start < lineEnd) addKey(text, start, lineEnd, bundle);
            int slashes = 0;
            while (lineEnd - slashes > lineStart && text.charAt(lineEnd - slashes - 1) == '\\') slashes++;
            continued = !comment && slashes % 2 == 1;
            lineStart = lineEnd + 1;
        }
    }

    private static void addKey(String text, int start, int lineEnd, Bundle bundle) {
        StringBuilder key = new StringBuilder();
        for (int i = start; i < lineEnd; i++) {
            char c = text.charAt(i);
            if (c == '=' || c == ':' || Character.isWhitespace(c)) break;
            if (c == '\\' && i + 1 < lineEnd) c = text.charAt(++i);
            key.append(c);
        }
        if (key.length() == 0) return;
        bundle.offsets.put(key.toString(), start);
        int dot = key.lastIndexOf(".");
        if (dot > 0) bundle.groups.add(key.substring(0, dot));
    }
}
