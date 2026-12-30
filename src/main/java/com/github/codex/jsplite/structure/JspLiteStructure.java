package com.github.codex.jsplite.structure;

import com.github.codex.jsplite.JspLiteParserDefinition;
import com.github.codex.jsplite.lexer.JspLiteLexer;
import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.highlighter.EditorHighlighter;
import com.intellij.openapi.editor.highlighter.HighlighterIterator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiFile;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 토큰을 한 번 훑어 얻은 태그 짝, 함수, 주석 위치.
 * 파일이 바뀔 때마다 한 번만 만들고 접기, 구조 보기, 경고, 짝 표시가 함께 쓴다.
 */
public final class JspLiteStructure {
    private static final Set<String> VOID_TAGS = Set.of(
            "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr"
    );
    /** 주석이라도 JSP 컨테이너는 그 안의 커스텀 태그를 처리한다. */
    private static final Pattern TAG_IN_COMMENT = Pattern.compile(
            "<(/?)([A-Za-z_][\\w-]*:[A-Za-z_][\\w.-]*)(?:\"[^\"]*\"|'[^']*'|[^>\"'])*>"
    );

    private final CharSequence text;
    private final List<Tag> tags = new ArrayList<>();
    private final List<Function> functions = new ArrayList<>();
    private final List<TextRange> scriptlets = new ArrayList<>();
    private final List<TextRange> comments = new ArrayList<>();

    private JspLiteStructure(CharSequence text) {
        this.text = text;
    }

    public static @NotNull JspLiteStructure of(@NotNull PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> {
            Builder builder = new Builder(file.getViewProvider().getContents());
            addTokens(builder, file.getNode(), 0);
            return CachedValueProvider.Result.create(builder.build(), file);
        });
    }

    private static int addTokens(Builder builder, ASTNode parent, int offset) {
        for (ASTNode node = parent.getFirstChildNode(); node != null; node = node.getTreeNext()) {
            if (node.getElementType() == JspLiteParserDefinition.CHUNK) {
                offset = addTokens(builder, node, offset);
            } else {
                int end = offset + node.getTextLength();
                builder.add(node.getElementType(), offset, end);
                offset = end;
            }
        }
        return offset;
    }

    public static @NotNull JspLiteStructure of(@NotNull CharSequence text) {
        return of(text, 0);
    }

    /** .js 파일처럼 처음부터 스크립트인 텍스트. */
    public static @NotNull JspLiteStructure ofScript(@NotNull CharSequence text) {
        return of(text, JspLiteLexer.SCRIPT);
    }

    private static JspLiteStructure of(CharSequence text, int state) {
        Builder builder = new Builder(text);
        JspLiteLexer lexer = new JspLiteLexer();
        lexer.start(text, 0, text.length(), state);
        while (lexer.getTokenType() != null) {
            builder.add(lexer.getTokenType(), lexer.getTokenStart(), lexer.getTokenEnd());
            lexer.advance();
        }
        return builder.build();
    }

    /** 이미 계산된 에디터 토큰을 그대로 쓰므로 다시 렉싱하지 않는다. */
    public static @NotNull JspLiteStructure of(@NotNull CharSequence text, @NotNull EditorHighlighter highlighter) {
        Builder builder = new Builder(text);
        for (HighlighterIterator it = highlighter.createIterator(0); !it.atEnd(); it.advance()) {
            builder.add(it.getTokenType(), it.getStart(), it.getEnd());
        }
        return builder.build();
    }

    public @NotNull List<Tag> tags() {
        return tags;
    }

    public @NotNull List<Function> functions() {
        return functions;
    }

    public @NotNull List<TextRange> scriptlets() {
        return scriptlets;
    }

    public @NotNull List<TextRange> comments() {
        return comments;
    }

    public @Nullable Tag tagNameAt(int offset) {
        for (Tag tag : tags) {
            if (offset >= tag.nameStart && offset <= tag.nameEnd) return tag;
        }
        return null;
    }

    /** 위치는 그대로 두고 주석만 공백으로 바꾼 텍스트. */
    public @NotNull String textWithoutComments() {
        StringBuilder result = new StringBuilder(text);
        for (TextRange comment : comments) {
            for (int i = comment.getStartOffset(); i < comment.getEndOffset(); i++) {
                char c = result.charAt(i);
                if (c != '\n' && c != '\r') result.setCharAt(i, ' ');
            }
        }
        return result.toString();
    }

    public static final class Tag {
        private final String name;
        private final int start;
        private final int end;
        private final int nameStart;
        private final int nameEnd;
        private final boolean closing;
        private final boolean selfClosing;
        private Tag partner;

        private Tag(String name, int start, int end, int nameStart, boolean closing, boolean selfClosing) {
            this.name = name;
            this.start = start;
            this.end = end;
            this.nameStart = nameStart;
            this.nameEnd = nameStart + name.length();
            this.closing = closing;
            this.selfClosing = selfClosing;
        }

        public String name() {
            return name;
        }

        public int start() {
            return start;
        }

        public int end() {
            return end;
        }

        public TextRange nameRange() {
            return TextRange.create(nameStart, nameEnd);
        }

        public boolean closing() {
            return closing;
        }

        public boolean selfClosing() {
            return selfClosing;
        }

        public @Nullable Tag partner() {
            return partner;
        }

        public boolean prefixed() {
            return name.indexOf(':') > 0;
        }

        public String prefix() {
            return name.substring(0, Math.max(0, name.indexOf(':')));
        }

        /** 닫는 태그가 필요한 여는 태그인지. */
        public boolean needsClosing() {
            return !closing && !selfClosing && (prefixed() || !VOID_TAGS.contains(name.toLowerCase()));
        }
    }

    public static final class Function {
        private final String name;
        private final int nameOffset;
        private final int bodyStart;
        private final boolean java;
        private final String owner;
        private int bodyEnd = -1;

        private Function(String name, int nameOffset, int bodyStart, boolean java, String owner) {
            this.owner = owner;
            this.name = name;
            this.nameOffset = nameOffset;
            this.bodyStart = bodyStart;
            this.java = java;
        }

        public String name() {
            return name;
        }

        public int nameOffset() {
            return nameOffset;
        }

        /** app.save면 "app". 전역 함수면 null, 이름 없는 객체의 콜백이면 빈 문자열. */
        public @Nullable String owner() {
            return owner;
        }

        public boolean java() {
            return java;
        }

        /** 중괄호를 포함한 본문. 닫히지 않았으면 null. */
        public @Nullable TextRange body() {
            return bodyEnd < 0 ? null : TextRange.create(bodyStart, bodyEnd);
        }
    }

    private static final class PendingTag {
        private final int start;
        private boolean closing;
        private int nameStart = -1;
        private int nameEnd;
        private int slashEnd = -1;

        private PendingTag(int start) {
            this.start = start;
        }
    }

    /** JS와 자바는 한 파일에 섞여 나오므로 괄호 짝을 따로 센다. */
    private final class Code {
        private final boolean java;
        private final List<IElementType> types = new ArrayList<>();
        private final List<TextRange> ranges = new ArrayList<>();
        private final Deque<Integer> parens = new ArrayDeque<>();
        private final Deque<Function> braces = new ArrayDeque<>();
        private int lastOpenParen = -1;

        private Code(boolean java) {
            this.java = java;
        }

        private void add(IElementType type, int start, int end) {
            if (type == JspLiteTokenTypes.LPAREN) {
                parens.push(types.size());
            } else if (type == JspLiteTokenTypes.RPAREN) {
                lastOpenParen = parens.isEmpty() ? -1 : parens.pop();
            } else if (type == JspLiteTokenTypes.LBRACE) {
                Function function = functionBefore(start);
                if (function != null) functions.add(function);
                braces.push(function != null ? function : new Function(objectName(), start, start, java, null));
            } else if (type == JspLiteTokenTypes.RBRACE && !braces.isEmpty()) {
                braces.pop().bodyEnd = end;
            }
            types.add(type);
            ranges.add(TextRange.create(start, end));
        }

        private @Nullable Function functionBefore(int brace) {
            int i = types.size() - 1;
            boolean arrow = !java && is(i, ">") && is(i - 1, "=");
            if (arrow) i -= 2;
            int beforeParams;
            if (type(i) == JspLiteTokenTypes.RPAREN) {
                if (lastOpenParen < 0) return null;
                beforeParams = lastOpenParen - 1;
            } else if (arrow) {
                beforeParams = i - 1;
            } else {
                return null;
            }

            if (is(beforeParams, "async")) beforeParams--;
            if (arrow || is(beforeParams, "function")) {
                if (!arrow) beforeParams--;
                if (is(beforeParams, "async")) beforeParams--;
                return is(beforeParams, "=") || is(beforeParams, ":") ? function(beforeParams - 1, brace, is(beforeParams, ":")) : null;
            }
            if (!isName(beforeParams)) return null;
            int previous = beforeParams - 1;
            if (is(previous, "function")) return function(beforeParams, brace, false);
            boolean declaration = java
                    ? isName(previous) || type(previous) == JspLiteTokenTypes.KEYWORD && !is(previous, "new")
                        && !is(previous, "return") && !is(previous, "else") || is(previous, ">") || is(previous, "]")
                    : is(previous, "{") || is(previous, ",") || is(previous, "}") || is(previous, "get") || is(previous, "set")
                        || is(previous, "async") || is(previous, "static");
            return declaration ? function(beforeParams, brace, !java) : null;
        }

        /** form = { 또는 form : { 처럼 이름 붙은 객체의 '{'면 그 이름. */
        private String objectName() {
            int last = types.size() - 1;
            if (java || !is(last, "=") && !is(last, ":") || !isName(last - 1)) return "";
            return ranges.get(last - 1).subSequence(text).toString();
        }

        private @Nullable String ownerOf(int nameIndex, boolean member) {
            if (java) return null;
            if (member) return braces.isEmpty() ? "" : braces.peek().name;
            if (!is(nameIndex - 1, ".") || !isName(nameIndex - 2) && type(nameIndex - 2) != JspLiteTokenTypes.KEYWORD) {
                return is(nameIndex - 1, ".") ? "" : null;
            }
            String owner = ranges.get(nameIndex - 2).subSequence(text).toString();
            return "window".equals(owner) ? null : owner;
        }

        private @Nullable Function function(int nameIndex, int brace, boolean member) {
            TextRange range = nameIndex < 0 ? null : ranges.get(nameIndex);
            if (range == null) return null;
            if (type(nameIndex) == JspLiteTokenTypes.STRING && range.getLength() > 2) {
                range = TextRange.create(range.getStartOffset() + 1, range.getEndOffset() - 1);
            } else if (!isName(nameIndex)) {
                return null;
            }
            return new Function(range.subSequence(text).toString(), range.getStartOffset(), brace, java, ownerOf(nameIndex, member));
        }

        private boolean isName(int index) {
            IElementType type = type(index);
            return type == JspLiteTokenTypes.FUNCTION || type == JspLiteTokenTypes.VARIABLE || type == JspLiteTokenTypes.PROPERTY
                    || type == JspLiteTokenTypes.PARAMETER;
        }

        private @Nullable IElementType type(int index) {
            return index < 0 ? null : types.get(index);
        }

        private boolean is(int index, String value) {
            if (index < 0) return false;
            TextRange range = ranges.get(index);
            return range.getLength() == value.length() && matches(range.getStartOffset(), value);
        }
    }

    private boolean matches(int offset, String value) {
        if (offset + value.length() > text.length()) return false;
        for (int i = 0; i < value.length(); i++) {
            if (text.charAt(offset + i) != value.charAt(i)) return false;
        }
        return true;
    }

    private static final class Builder {
        private final JspLiteStructure result;
        private final Deque<PendingTag> pending = new ArrayDeque<>();
        private final Code script;
        private final Code java;
        private int javaStart = -1;
        private int count;

        private Builder(CharSequence text) {
            result = new JspLiteStructure(text);
            script = result.new Code(false);
            java = result.new Code(true);
        }

        private void add(IElementType type, int start, int end) {
            if ((++count & 1023) == 0) ProgressManager.checkCanceled();
            if (type == TokenType.WHITE_SPACE || type == JspLiteTokenTypes.TEXT) return;

            if (type == JspLiteTokenTypes.JSP_SCRIPTLET || type == JspLiteTokenTypes.JSP_DECLARATION || type == JspLiteTokenTypes.JSP_EXPRESSION) {
                if (result.matches(start, "<%")) {
                    javaStart = start;
                } else {
                    if (type != JspLiteTokenTypes.JSP_EXPRESSION && javaStart >= 0) result.scriptlets.add(TextRange.create(javaStart, end));
                    javaStart = -1;
                }
            } else if (type == JspLiteTokenTypes.JSP_COMMENT) {
                result.comments.add(TextRange.create(start, end));
            } else if (type == JspLiteTokenTypes.HTML_COMMENT || type == JspLiteTokenTypes.CODE_COMMENT) {
                result.comments.add(TextRange.create(start, end));
                if (javaStart < 0) addTagsInComment(start, end);
            } else if (type == JspLiteTokenTypes.HTML_TAG) {
                addTagToken(start, end);
            } else if (type != JspLiteTokenTypes.HTML_ATTRIBUTE && type != JspLiteTokenTypes.HTML_STRING
                    && type != JspLiteTokenTypes.EL_EXPRESSION && type != JspLiteTokenTypes.JSP_DIRECTIVE) {
                (javaStart >= 0 ? java : script).add(type, start, end);
            }
        }

        private void addTagsInComment(int start, int end) {
            CharSequence comment = result.text.subSequence(start, end);
            Matcher matcher = TAG_IN_COMMENT.matcher(comment);
            while (matcher.find()) {
                boolean selfClosing = comment.charAt(matcher.end() - 2) == '/';
                result.tags.add(new Tag(matcher.group(2), start + matcher.start(), start + matcher.end(), start + matcher.start(2),
                        !matcher.group(1).isEmpty(), selfClosing));
            }
        }

        private void addTagToken(int start, int end) {
            char c = result.text.charAt(start);
            PendingTag tag = pending.peek();
            if (c == '<') {
                if (tag != null && !isPrefixed(start)) pending.clear();
                pending.push(new PendingTag(start));
            } else if (tag == null) {
                return;
            } else if (c == '/') {
                if (tag.nameStart < 0) tag.closing = true;
                else tag.slashEnd = end;
            } else if (c == '>') {
                pending.pop();
                if (tag.nameStart < 0) return;
                String name = result.text.subSequence(tag.nameStart, tag.nameEnd).toString();
                result.tags.add(new Tag(name, tag.start, end, tag.nameStart, tag.closing, tag.slashEnd == start));
            } else if (tag.nameStart < 0) {
                tag.nameStart = start;
                tag.nameEnd = end;
            }
        }

        private boolean isPrefixed(int tagStart) {
            CharSequence text = result.text;
            int i = tagStart + 1;
            if (i < text.length() && text.charAt(i) == '/') i++;
            int nameStart = i;
            while (i < text.length() && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_')) i++;
            return i > nameStart && i < text.length() && text.charAt(i) == ':';
        }

        private JspLiteStructure build() {
            // 조건문 안에 HTML 태그의 한쪽만 있는 경우가 흔해서 HTML과 커스텀 태그의 짝을 따로 맞춘다.
            Map<Boolean, Deque<Tag>> open = new HashMap<>();
            open.put(true, new ArrayDeque<>());
            open.put(false, new ArrayDeque<>());
            Map<String, Integer> openCounts = new HashMap<>();
            for (Tag tag : result.tags) {
                Deque<Tag> stack = open.get(tag.prefixed());
                String key = tag.prefixed() ? tag.name : tag.name.toLowerCase();
                if (tag.needsClosing()) {
                    stack.push(tag);
                    openCounts.merge(key, 1, Integer::sum);
                } else if (tag.closing && openCounts.getOrDefault(key, 0) > 0) {
                    while (true) {
                        Tag candidate = stack.pop();
                        String candidateKey = candidate.prefixed() ? candidate.name : candidate.name.toLowerCase();
                        openCounts.merge(candidateKey, -1, Integer::sum);
                        if (!candidateKey.equals(key)) continue;
                        candidate.partner = tag;
                        tag.partner = candidate;
                        break;
                    }
                }
            }
            return result;
        }
    }
}
