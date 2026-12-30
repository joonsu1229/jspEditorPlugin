package com.github.codex.jsplite.lexer;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.regex.Pattern;

public final class JspLiteLexer extends LexerBase {
    // 상태 = host(바깥 영역) + inner(JSP/EL 내부) + 문자열 따옴표 + 문자열 안에 중첩된 태그.
    // 증분 하이라이팅은 상태 0(TOP)인 토큰부터 다시 시작하므로, TOP은 줄 단위로 안전한 위치에서만 쓴다.
    private static final int TOP = 0;
    private static final int HTML_TAG = 1;
    private static final int HTML_SCRIPT_TAG = 2;
    private static final int HTML_STYLE_TAG = 3;
    /** .js 파일처럼 처음부터 스크립트인 텍스트의 시작 상태로도 쓴다. */
    public static final int SCRIPT = 4;
    private static final int STYLE = 5;
    private static final int HTML_TAG_IN_SCRIPT = 6;
    private static final int HTML_TAG_IN_STYLE = 7;
    /** 최상위 영역에서 줄 중간. */
    private static final int TOP_LINE = 8;
    /** 최상위 영역에서 태그 뒤. 줄이 끝날 때까지 일반 텍스트로 본다. */
    private static final int TOP_TEXT = 9;
    private static final int HOST_MASK = 0xF;

    private static final int JSP_DIRECTIVE = 1 << 4;
    private static final int JSP_SCRIPTLET = 2 << 4;
    private static final int JSP_EXPRESSION = 3 << 4;
    private static final int JSP_DECLARATION = 4 << 4;
    private static final int EL = 5 << 4;
    private static final int INNER_MASK = 0x7 << 4;

    private static final int QUOTE_SHIFT = 7;
    private static final int QUOTE_MASK = 0x3 << QUOTE_SHIFT;
    private static final int NESTED_TAG = 1 << 9;
    private static final int NESTED_QUOTE_SHIFT = 10;
    private static final int NESTED_QUOTE_MASK = 0x3 << NESTED_QUOTE_SHIFT;
    private static final int STATE_LIMIT = 1 << 12;
    private static final String QUOTES = "\0\"'`";

    /** 주석 토글처럼 렉서 밖에서 위치의 언어를 알아야 할 때 쓰는 구분. */
    public enum Context { HTML, SCRIPT, STYLE, JAVA }

    private static final Set<String> CODE_KEYWORDS = Set.of(
            "abstract", "as", "async", "await", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "debugger", "default", "delete", "do", "double", "else", "enum", "export",
            "extends", "false", "final", "finally", "float", "for", "from", "function", "get", "if", "implements",
            "import", "in", "instanceof", "int", "interface", "let", "long", "new", "null", "of", "package",
            "private", "protected", "public", "return", "set", "static", "super", "switch", "this", "throw",
            "throws", "true", "try", "typeof", "undefined", "var", "void", "while", "with", "yield"
    );

    private static final Set<String> EL_KEYWORDS = Set.of(
            "and", "div", "empty", "eq", "false", "ge", "gt", "le", "lt", "mod", "ne", "not", "null", "or", "true"
    );

    private static final Set<String> DECLARATION_PRECEDERS = Set.of(
            "boolean", "byte", "char", "double", "float", "int", "long", "short", "void", "String", "Object",
            "Boolean", "Byte", "Character", "Double", "Float", "Integer", "Long", "Short", "List", "Map", "Set",
            "var", "let", "const"
    );

    private static final Pattern EMBEDDED = Pattern.compile("<%.*?(?:%>|$)|[$#]\\{[^}]*}");
    private static final Pattern ENTITY_END = Pattern.compile("&#?\\w+;$");
    private static final Pattern BARE_CODE = Pattern.compile(
            "^(?://|/\\*)"
                    + "|^(?:function|class)\\s+[A-Za-z_$]"
                    + "|^(?:var|let|const)\\s+[A-Za-z_$][\\w$]*\\s*(?:[=;,]|$)"
                    + "|^(?:if|for|while|switch|catch)\\s*\\("
                    + "|^(?:try|do|else|finally)\\s*(?:\\{|$)"
                    + "|^(?:return|break|continue|debugger)\\s*$"
                    + "|^[\\[\\]{}]"
                    + "|[;{}]$"
                    // 대입문: a.b = 1
                    + "|^[A-Za-z_$][\\w$.\\[\\]'\"]*\\s*[-+*/%|&]?=(?!=)"
                    // 객체 리터럴: a: 1, 'b': foo,
                    + "|^(?:[A-Za-z_$][\\w$]*|'[^']*'|\"[^\"]*\")\\s*:\\s*(?:.*[,\\[(]$|['\"\\d\\[{]|function\\b|(?:true|false|null)\\b)"
                    // 줄이 이어지는 호출문: foo(a, / .done(function(
                    + "|^\\.?[A-Za-z_$][\\w$.]*\\(.*[,(]$"
                    + "|\\$\\(|\\$\\.|\\b(?:document|window|console)\\.\\w"
    );

    private CharSequence buffer = "";
    private int endOffset;
    private int tokenStart;
    private int tokenEnd;
    private int state;
    private IElementType tokenType;
    private int bareLineStart;
    private int bareLineEnd;
    private boolean bareLineIsCode;

    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        this.buffer = buffer;
        this.endOffset = endOffset;
        this.tokenStart = startOffset;
        this.tokenEnd = startOffset;
        this.state = initialState >= 0 && initialState < STATE_LIMIT ? initialState : TOP;
        this.bareLineStart = -1;
        this.bareLineEnd = -1;
        locateToken();
    }

    @Override
    public int getState() {
        return state;
    }

    @Override
    public @Nullable IElementType getTokenType() {
        return tokenType;
    }

    @Override
    public int getTokenStart() {
        return tokenStart;
    }

    @Override
    public int getTokenEnd() {
        return tokenEnd;
    }

    @Override
    public void advance() {
        tokenStart = tokenEnd;
        locateToken();
    }

    @Override
    public @NotNull CharSequence getBufferSequence() {
        return buffer;
    }

    @Override
    public int getBufferEnd() {
        return endOffset;
    }

    /** 현재 토큰이 끝난 지점의 언어. */
    public @NotNull Context getContext() {
        int inner = state & INNER_MASK;
        if (inner == JSP_SCRIPTLET || inner == JSP_EXPRESSION || inner == JSP_DECLARATION) return Context.JAVA;
        if (inner != 0) return Context.HTML;
        int host = state & HOST_MASK;
        if (host == SCRIPT) return Context.SCRIPT;
        if (host == STYLE) return Context.STYLE;
        return Context.HTML;
    }

    private void locateToken() {
        if (tokenStart >= endOffset) {
            tokenType = null;
            tokenEnd = tokenStart;
            return;
        }

        if (startsWith(tokenStart, "<%--")) {
            tokenType = JspLiteTokenTypes.JSP_COMMENT;
            tokenEnd = untilAfter(tokenStart + 4, "--%>");
            return;
        }
        if (startsWith(tokenStart, "<%@")) {
            openInner(JspLiteTokenTypes.JSP_DIRECTIVE, 3, JSP_DIRECTIVE);
            return;
        }
        if (startsWith(tokenStart, "<%=")) {
            openInner(JspLiteTokenTypes.JSP_EXPRESSION, 3, JSP_EXPRESSION);
            return;
        }
        if (startsWith(tokenStart, "<%!")) {
            openInner(JspLiteTokenTypes.JSP_DECLARATION, 3, JSP_DECLARATION);
            return;
        }
        if (startsWith(tokenStart, "<%")) {
            openInner(JspLiteTokenTypes.JSP_SCRIPTLET, 2, JSP_SCRIPTLET);
            return;
        }

        int inner = state & INNER_MASK;
        if (inner == 0 && isElStart(tokenStart)) {
            openInner(JspLiteTokenTypes.EL_EXPRESSION, 2, EL);
            return;
        }

        int afterInner = state & ~INNER_MASK;
        switch (inner) {
            case JSP_DIRECTIVE:
                lexDirective(afterInner);
                return;
            case JSP_SCRIPTLET:
                lexCode("%>", JspLiteTokenTypes.JSP_SCRIPTLET, CODE_KEYWORDS, afterInner);
                return;
            case JSP_EXPRESSION:
                lexCode("%>", JspLiteTokenTypes.JSP_EXPRESSION, CODE_KEYWORDS, afterInner);
                return;
            case JSP_DECLARATION:
                lexCode("%>", JspLiteTokenTypes.JSP_DECLARATION, CODE_KEYWORDS, afterInner);
                return;
            case EL:
                if (charAt(tokenStart) == '}' && closesElBrace(tokenStart)) {
                    tokenType = JspLiteTokenTypes.RBRACE;
                    tokenEnd = tokenStart + 1;
                    return;
                }
                lexCode("}", JspLiteTokenTypes.EL_EXPRESSION, EL_KEYWORDS, afterInner);
                return;
            default:
                break;
        }

        if ((state & NESTED_QUOTE_MASK) != 0) {
            lexQuoted(NESTED_QUOTE_SHIFT, tokenStart);
            return;
        }
        if ((state & NESTED_TAG) != 0) {
            lexNestedTag();
            return;
        }
        if ((state & QUOTE_MASK) != 0) {
            lexQuoted(QUOTE_SHIFT, tokenStart);
            return;
        }

        switch (state) {
            case HTML_TAG:
            case HTML_SCRIPT_TAG:
            case HTML_STYLE_TAG:
            case HTML_TAG_IN_SCRIPT:
            case HTML_TAG_IN_STYLE:
                lexHtmlTag();
                break;
            case SCRIPT:
                lexScript();
                break;
            case STYLE:
                lexStyle();
                break;
            default:
                lexTop();
        }
    }

    private void openInner(IElementType type, int length, int inner) {
        tokenType = type;
        tokenEnd = tokenStart + length;
        int host = state & ~INNER_MASK;
        state = (host == TOP ? TOP_LINE : host) | inner;
    }

    /** 문자열을 여는 따옴표를 만났을 때. 안에 JSP/EL/커스텀 태그가 있으면 그 앞까지만 토큰으로 끊는다. */
    private void openQuoted(int shift, char quote) {
        state |= QUOTES.indexOf(quote) << shift;
        lexQuoted(shift, tokenStart + 1);
    }

    private void lexQuoted(int shift, int from) {
        int mask = 0x3 << shift;
        char quote = QUOTES.charAt((state & mask) >> shift);
        boolean script = (state & HOST_MASK) == SCRIPT && (state & NESTED_TAG) == 0;
        tokenType = script ? JspLiteTokenTypes.STRING : JspLiteTokenTypes.HTML_STRING;
        for (int i = from; i < endOffset; i++) {
            char c = buffer.charAt(i);
            if (c == quote && !isEscaped(i, from)) {
                tokenEnd = i + 1;
                state &= ~mask;
                return;
            }
            boolean lineBreak = script && quote != '`' && (c == '\n' || c == '\r') && !isEscaped(i, from);
            if (lineBreak || (script && startsWithIgnoreCase(i, "</script"))) {
                state &= ~mask;
                if (i > tokenStart) {
                    tokenEnd = i;
                } else {
                    locateToken();
                }
                return;
            }
            boolean nestedTag = shift == QUOTE_SHIFT && c == '<' && isPrefixedTagStart(i);
            if (nestedTag || startsWith(i, "<%") || isElStart(i)) {
                if (i > tokenStart) {
                    tokenEnd = i;
                } else {
                    tokenType = JspLiteTokenTypes.HTML_TAG;
                    tokenEnd = i + 1;
                    state |= NESTED_TAG;
                }
                return;
            }
        }
        tokenEnd = endOffset;
    }

    /** value="<c:out value="${x}"/>" 처럼 문자열 안에 들어 있는 커스텀 태그. */
    private void lexNestedTag() {
        char c = charAt(tokenStart);
        if (c == '>') {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            state &= ~NESTED_TAG;
        } else if (c == '"' || c == '\'') {
            openQuoted(NESTED_QUOTE_SHIFT, c);
        } else {
            lexTagContent(c);
        }
    }

    private void lexTop() {
        if (startsWith(tokenStart, "<!--")) {
            tokenType = JspLiteTokenTypes.HTML_COMMENT;
            tokenEnd = untilAfter(tokenStart + 4, "-->");
            state = TOP_TEXT;
            return;
        }
        if (startsWithIgnoreCase(tokenStart, "<!doctype")) {
            tokenType = JspLiteTokenTypes.DOCTYPE;
            tokenEnd = untilAfter(tokenStart + 2, ">");
            state = TOP_TEXT;
            return;
        }
        char c = charAt(tokenStart);
        if (Character.isWhitespace(c)) {
            tokenType = JspLiteTokenTypes.WHITE_SPACE;
            tokenEnd = runWhitespace(tokenStart);
            if (containsLineBreak(tokenStart, tokenEnd)) state = TOP;
            return;
        }
        if (c == '<' && looksLikeTagStart(tokenStart)) {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            state = HTML_TAG;
            return;
        }
        if (state == TOP) state = TOP_LINE;
        if (state == TOP_LINE && looksLikeBareCodeLine(tokenStart)) {
            lexTopCode();
            return;
        }
        tokenType = JspLiteTokenTypes.TEXT;
        tokenEnd = nextTopTextBoundary(tokenStart + 1);
    }

    private void lexTopCode() {
        int boundary = currentLineEnd(tokenStart + 1);
        char c = charAt(tokenStart);
        if (startsWith(tokenStart, "//")) {
            tokenType = JspLiteTokenTypes.CODE_COMMENT;
            tokenEnd = Math.min(untilLineEnd(tokenStart + 2), boundary);
            return;
        }
        if (startsWith(tokenStart, "/*")) {
            tokenType = JspLiteTokenTypes.CODE_COMMENT;
            tokenEnd = indexOf(tokenStart + 2, "*/") < 0 ? boundary : untilAfter(tokenStart + 2, "*/");
            return;
        }
        if (c == '"' || c == '\'' || c == '`') {
            tokenType = JspLiteTokenTypes.STRING;
            tokenEnd = Math.min(quotedEnd(tokenStart, c), boundary);
            return;
        }
        if (Character.isDigit(c)) {
            tokenType = JspLiteTokenTypes.NUMBER;
            tokenEnd = Math.min(runNumber(tokenStart), boundary);
            return;
        }
        if (isNameStart(c)) {
            tokenEnd = Math.min(runCodeName(tokenStart), boundary);
            String word = slice(tokenStart, tokenEnd);
            tokenType = CODE_KEYWORDS.contains(word) && previousNonWhitespace(tokenStart) != '.' ? JspLiteTokenTypes.KEYWORD : classifyCodeIdentifier(tokenStart, tokenEnd);
            return;
        }
        tokenType = operatorType(c);
        tokenEnd = Math.min(tokenStart + 1, boundary);
    }

    private void lexHtmlTag() {
        char c = charAt(tokenStart);
        if (c == '>') {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            if (state == HTML_SCRIPT_TAG) {
                state = SCRIPT;
            } else if (state == HTML_STYLE_TAG) {
                state = STYLE;
            } else if (state == HTML_TAG_IN_SCRIPT) {
                state = SCRIPT;
            } else if (state == HTML_TAG_IN_STYLE) {
                state = STYLE;
            } else {
                state = TOP_TEXT;
            }
            return;
        }
        if (c == '<' && isPrefixedTagStart(tokenStart)) {
            // <option <c:if test="${a}">selected</c:if>> 처럼 태그 안에 바로 들어 있는 커스텀 태그
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            state |= NESTED_TAG;
            return;
        }
        if (c == '<' && looksLikeTagStart(tokenStart)) {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            boolean insideCode = state == HTML_TAG_IN_SCRIPT && !startsWithIgnoreCase(tokenStart, "</script")
                    || state == HTML_TAG_IN_STYLE && !startsWithIgnoreCase(tokenStart, "</style");
            if (!insideCode) state = HTML_TAG;
            return;
        }
        if (c == '"' || c == '\'') {
            openQuoted(QUOTE_SHIFT, c);
            return;
        }
        lexTagContent(c);
        if (state == HTML_TAG && tokenType == JspLiteTokenTypes.HTML_TAG && previousNonWhitespace(tokenStart) == '<') {
            String word = slice(tokenStart, tokenEnd);
            if ("script".equalsIgnoreCase(word)) state = HTML_SCRIPT_TAG;
            else if ("style".equalsIgnoreCase(word)) state = HTML_STYLE_TAG;
        }
    }

    private void lexTagContent(char c) {
        if (Character.isWhitespace(c)) {
            tokenType = JspLiteTokenTypes.WHITE_SPACE;
            tokenEnd = runWhitespace(tokenStart);
            return;
        }
        if (isNameStart(c)) {
            tokenEnd = runName(tokenStart);
            tokenType = isTagName(tokenStart) ? JspLiteTokenTypes.HTML_TAG : JspLiteTokenTypes.HTML_ATTRIBUTE;
            return;
        }
        tokenType = JspLiteTokenTypes.HTML_TAG;
        tokenEnd = tokenStart + 1;
    }

    private void lexDirective(int closeState) {
        if (startsWith(tokenStart, "%>")) {
            tokenType = JspLiteTokenTypes.JSP_DIRECTIVE;
            tokenEnd = tokenStart + 2;
            state = closeState;
            return;
        }
        char c = charAt(tokenStart);
        if (Character.isWhitespace(c)) {
            tokenType = JspLiteTokenTypes.WHITE_SPACE;
            tokenEnd = runWhitespace(tokenStart);
            return;
        }
        if (c == '"' || c == '\'') {
            tokenType = JspLiteTokenTypes.HTML_STRING;
            tokenEnd = quotedEndBeforeBoundary(tokenStart, c, "%>");
            return;
        }
        if (c == '=' || c == '/' || c == '%' || c == '>') {
            tokenType = JspLiteTokenTypes.JSP_DIRECTIVE;
            tokenEnd = tokenStart + 1;
            return;
        }
        tokenEnd = Math.max(tokenStart + 1, runName(tokenStart));
        tokenType = previousNonWhitespace(tokenStart) == '@' ? JspLiteTokenTypes.JSP_DIRECTIVE : JspLiteTokenTypes.HTML_ATTRIBUTE;
    }

    private void lexScript() {
        if (startsWithIgnoreCase(tokenStart, "</script")) {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            state = HTML_TAG;
            return;
        }
        if (startsWith(tokenStart, "<!--")) {
            tokenType = JspLiteTokenTypes.CODE_COMMENT;
            tokenEnd = untilLineEnd(tokenStart + 4);
            state = SCRIPT;
            return;
        }
        char c = charAt(tokenStart);
        if (c == '<' && isTagInScript(tokenStart)) {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            state = HTML_TAG_IN_SCRIPT;
            return;
        }
        if (c == '"' || c == '\'' || c == '`') {
            openQuoted(QUOTE_SHIFT, c);
            return;
        }
        int regexEnd = c == '/' ? regexEnd(buffer, tokenStart, endOffset) : -1;
        if (regexEnd >= 0) {
            tokenType = JspLiteTokenTypes.STRING;
            tokenEnd = regexEnd;
            return;
        }
        lexCode("</script", JspLiteTokenTypes.IDENTIFIER, CODE_KEYWORDS, SCRIPT);
    }

    private void lexStyle() {
        if (startsWithIgnoreCase(tokenStart, "</style")) {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            state = HTML_TAG;
            return;
        }
        if (charAt(tokenStart) == '<' && looksLikeTagStart(tokenStart)) {
            tokenType = JspLiteTokenTypes.HTML_TAG;
            tokenEnd = tokenStart + 1;
            state = HTML_TAG_IN_STYLE;
            return;
        }
        char c = charAt(tokenStart);
        if (Character.isWhitespace(c)) {
            tokenType = JspLiteTokenTypes.WHITE_SPACE;
            tokenEnd = runWhitespace(tokenStart);
            state = STYLE;
            return;
        }
        if (startsWith(tokenStart, "/*")) {
            tokenType = JspLiteTokenTypes.CODE_COMMENT;
            tokenEnd = untilAfter(tokenStart + 2, "*/");
            state = STYLE;
            return;
        }
        if (c == '"' || c == '\'') {
            tokenType = JspLiteTokenTypes.STRING;
            tokenEnd = quotedEnd(tokenStart, c);
            state = STYLE;
            return;
        }
        if (Character.isDigit(c)) {
            tokenType = JspLiteTokenTypes.NUMBER;
            tokenEnd = runCssNumber(tokenStart);
            state = STYLE;
            return;
        }
        if (isCssNameStart(c)) {
            tokenEnd = runCssName(tokenStart);
            tokenType = classifyCssIdentifier(tokenStart, tokenEnd);
            state = STYLE;
            return;
        }
        tokenType = operatorType(c);
        tokenEnd = tokenStart + 1;
        state = STYLE;
    }

    private void lexCode(String closeMarker, IElementType fallbackType, Set<String> keywords, int closeState) {
        if (startsWithIgnoreCase(tokenStart, closeMarker)) {
            tokenType = fallbackType;
            tokenEnd = tokenStart + closeMarker.length();
            state = closeState;
            return;
        }
        char c = charAt(tokenStart);
        if (Character.isWhitespace(c)) {
            tokenType = JspLiteTokenTypes.WHITE_SPACE;
            tokenEnd = runWhitespace(tokenStart);
            return;
        }
        if (startsWith(tokenStart, "//")) {
            tokenType = JspLiteTokenTypes.CODE_COMMENT;
            tokenEnd = lineEndBeforeBoundary(tokenStart + 2, closeMarker);
            return;
        }
        if (startsWith(tokenStart, "/*")) {
            tokenType = JspLiteTokenTypes.CODE_COMMENT;
            tokenEnd = untilAfterBeforeBoundary(tokenStart + 2, "*/", closeMarker);
            return;
        }
        if (c == '"' || c == '\'' || c == '`') {
            tokenType = JspLiteTokenTypes.STRING;
            tokenEnd = quotedEndBeforeBoundary(tokenStart, c, closeMarker);
            return;
        }
        if (Character.isDigit(c)) {
            tokenType = JspLiteTokenTypes.NUMBER;
            tokenEnd = runNumber(tokenStart);
            return;
        }
        if (isNameStart(c)) {
            tokenEnd = runCodeName(tokenStart);
            String word = slice(tokenStart, tokenEnd);
            tokenType = keywords.contains(word) && previousNonWhitespace(tokenStart) != '.' ? JspLiteTokenTypes.KEYWORD : classifyCodeIdentifier(tokenStart, tokenEnd);
            return;
        }
        tokenType = operatorType(c);
        tokenEnd = tokenStart + 1;
    }

    /**
     * offset의 '/'가 JS 정규식 리터럴의 시작이면 그 끝을, 아니면 -1을 돌려준다.
     * 정규식 안의 따옴표나 별표를 문자열, 주석의 시작으로 보면 뒤쪽 코드가 통째로 사라진다.
     */
    public static int regexEnd(@NotNull CharSequence text, int offset, int end) {
        if (offset + 1 >= end || text.charAt(offset + 1) == '/' || text.charAt(offset + 1) == '*') return -1;
        int before = offset - 1;
        while (before >= 0 && Character.isWhitespace(text.charAt(before))) before--;
        if (before >= 0 && "(,=:[!&|?{;+".indexOf(text.charAt(before)) < 0 && !endsWithReturn(text, before + 1)) return -1;
        boolean inClass = false;
        for (int i = offset + 1; i < end; i++) {
            char c = text.charAt(i);
            char next = i + 1 < end ? text.charAt(i + 1) : '\0';
            // 줄 안에서 닫히지 않거나 JSP/EL이 섞이면 정규식으로 보지 않는다.
            if (c == '\n' || c == '\r' || c == '<' && next == '%' || c == '$' && next == '{') return -1;
            if (c == '\\') {
                if (next == '\n' || next == '\r') return -1;
                i++;
            } else if (c == '[') {
                inClass = true;
            } else if (c == ']') {
                inClass = false;
            } else if (c == '/' && !inClass) {
                i++;
                while (i < end && Character.isLetter(text.charAt(i))) i++;
                return i;
            }
        }
        return -1;
    }

    private static boolean endsWithReturn(CharSequence text, int end) {
        int start = end - "return".length();
        return start >= 0 && "return".contentEquals(text.subSequence(start, end))
                && (start == 0 || !Character.isJavaIdentifierPart(text.charAt(start - 1)));
    }

    private static IElementType operatorType(char c) {
        switch (c) {
            case '{':
                return JspLiteTokenTypes.LBRACE;
            case '}':
                return JspLiteTokenTypes.RBRACE;
            case '(':
                return JspLiteTokenTypes.LPAREN;
            case ')':
                return JspLiteTokenTypes.RPAREN;
            case '[':
                return JspLiteTokenTypes.LBRACKET;
            case ']':
                return JspLiteTokenTypes.RBRACKET;
            default:
                return JspLiteTokenTypes.OPERATOR;
        }
    }

    private IElementType classifyCodeIdentifier(int from, int to) {
        char next = nextNonWhitespace(to);
        if (next == '=' && nextWordAfterAssignment(to).equals("function")) return JspLiteTokenTypes.FUNCTION;
        if (previousWordIs(from, "function") || next == '(') return JspLiteTokenTypes.FUNCTION;
        if (previousNonWhitespace(from) == '.') return JspLiteTokenTypes.PROPERTY;
        if (next == '.') return JspLiteTokenTypes.VARIABLE;
        if (next == ':') return JspLiteTokenTypes.VARIABLE;
        String previousWord = previousWordBefore(from);
        if (insideParameterList(from)) return JspLiteTokenTypes.PARAMETER;
        if (DECLARATION_PRECEDERS.contains(previousWord) || previousNonWhitespace(from) == ',') return JspLiteTokenTypes.VARIABLE;
        return JspLiteTokenTypes.VARIABLE;
    }

    private IElementType classifyCssIdentifier(int from, int to) {
        if (charAt(from) == '@' || nextCssDelimiter(to) == '{') return JspLiteTokenTypes.CSS_SELECTOR;
        boolean value = false;
        for (int i = from - 1; i >= 0; i--) {
            char c = buffer.charAt(i);
            if (c == '}') {
                int el = elStartBefore(i);
                if (el < 0) return JspLiteTokenTypes.CSS_SELECTOR;
                i = el;
            } else if (c == ':') {
                value = true;
            } else if (c == ';' || c == '{') {
                return value ? JspLiteTokenTypes.CSS_VALUE : JspLiteTokenTypes.CSS_PROPERTY;
            } else if (c == '>') {
                break;
            }
        }
        return JspLiteTokenTypes.CSS_SELECTOR;
    }

    private char nextCssDelimiter(int offset) {
        for (int i = offset; i < endOffset; i++) {
            char c = buffer.charAt(i);
            if (isElStart(i)) {
                i = Math.max(i, untilAfter(i, "}") - 1);
            } else if (c == ';' || c == '{' || c == '}' || c == '<') {
                return c;
            }
        }
        return '\0';
    }

    /** closeBrace가 EL의 끝이면 EL 시작 위치, 아니면 -1. */
    private int elStartBefore(int closeBrace) {
        for (int i = closeBrace - 1; i > 0; i--) {
            char c = buffer.charAt(i);
            if (c == '}' || c == ';') return -1;
            if (c == '{') return isElStart(i - 1) ? i - 1 : -1;
        }
        return -1;
    }

    private boolean insideParameterList(int offset) {
        int depth = 0;
        for (int i = offset - 1; i >= 0; i--) {
            char c = buffer.charAt(i);
            if (c == ')') depth++;
            else if (c == '(') {
                if (depth == 0) return isDeclarationParameterList(i);
                depth--;
            } else if (c == '{' || c == ';') {
                return false;
            }
        }
        return false;
    }

    private boolean isDeclarationParameterList(int openParenOffset) {
        int nameStart = previousWordStartBefore(openParenOffset);
        if (nameStart < 0) return false;
        String declarationPreceder = previousWordBefore(nameStart);
        return "function".equals(declarationPreceder)
                || DECLARATION_PRECEDERS.contains(declarationPreceder)
                || isLikelyJavaType(declarationPreceder);
    }

    private boolean isLikelyJavaType(String word) {
        return !word.isEmpty() && Character.isUpperCase(word.charAt(0));
    }

    private String nextWordAfterAssignment(int offset) {
        int i = offset;
        while (i < endOffset && Character.isWhitespace(buffer.charAt(i))) i++;
        if (i >= endOffset || buffer.charAt(i) != '=') return "";
        i++;
        while (i < endOffset && Character.isWhitespace(buffer.charAt(i))) i++;
        int start = i;
        while (i < endOffset && isNamePart(buffer.charAt(i))) i++;
        return start < i ? slice(start, i) : "";
    }

    private boolean previousWordIs(int offset, String expected) {
        return previousWordBefore(offset).equals(expected);
    }

    private String previousWordBefore(int offset) {
        int start = previousWordStartBefore(offset);
        if (start < 0) return "";
        int end = start;
        while (end < endOffset && isNamePart(buffer.charAt(end))) end++;
        return slice(start, end);
    }

    private int previousWordStartBefore(int offset) {
        int i = offset - 1;
        while (i >= 0 && Character.isWhitespace(buffer.charAt(i))) i--;
        while (i >= 0 && !isNamePart(buffer.charAt(i))) i--;
        if (i < 0) return -1;
        while (i >= 0 && isNamePart(buffer.charAt(i))) i--;
        return i + 1;
    }

    private boolean startsWith(int offset, String value) {
        if (offset + value.length() > endOffset) return false;
        for (int i = 0; i < value.length(); i++) {
            if (buffer.charAt(offset + i) != value.charAt(i)) return false;
        }
        return true;
    }

    private boolean startsWithIgnoreCase(int offset, String value) {
        if (offset + value.length() > endOffset) return false;
        for (int i = 0; i < value.length(); i++) {
            if (Character.toLowerCase(buffer.charAt(offset + i)) != Character.toLowerCase(value.charAt(i))) return false;
        }
        return true;
    }

    private int indexOf(int from, String needle) {
        outer:
        for (int i = from; i <= endOffset - needle.length(); i++) {
            for (int j = 0; j < needle.length(); j++) {
                if (buffer.charAt(i + j) != needle.charAt(j)) continue outer;
            }
            return i;
        }
        return -1;
    }

    private int untilAfter(int from, String needle) {
        int found = indexOf(from, needle);
        return found < 0 ? endOffset : found + needle.length();
    }

    private int untilAfterBeforeBoundary(int from, String needle, String boundary) {
        int found = indexOf(from, needle);
        int boundaryOffset = indexOfIgnoreCase(from, boundary);
        if (found >= 0 && (boundaryOffset < 0 || found < boundaryOffset)) return found + needle.length();
        if (boundaryOffset >= 0) return boundaryOffset;
        return endOffset;
    }

    private int lineEndBeforeBoundary(int from, String boundary) {
        for (int i = from; i < endOffset; i++) {
            char c = buffer.charAt(i);
            if (c == '\n' || c == '\r' || startsWithIgnoreCase(i, boundary)) return i;
        }
        return endOffset;
    }

    private int untilLineEnd(int from) {
        return currentLineEnd(from);
    }

    private int currentLineEnd(int from) {
        for (int i = from; i < endOffset; i++) {
            char c = buffer.charAt(i);
            if (c == '\n' || c == '\r') return i;
        }
        return endOffset;
    }

    private int nextTopTextBoundary(int from) {
        for (int i = from; i < endOffset; i++) {
            char c = buffer.charAt(i);
            if (c == '\n' || c == '\r') return i;
            if (c == '<' || (c == '$' && i + 1 < endOffset && buffer.charAt(i + 1) == '{')
                    || (c == '#' && i + 1 < endOffset && buffer.charAt(i + 1) == '{')) return i;
        }
        return endOffset;
    }

    /** script 태그 없이 JS만 들어 있는 조각 파일(jspf 등)을 위한 줄 단위 판정. 일반 문장은 코드로 보지 않는다. */
    private boolean looksLikeBareCodeLine(int offset) {
        if (offset >= bareLineStart && offset < bareLineEnd) return bareLineIsCode;

        int lineStart = offset;
        while (lineStart > 0 && buffer.charAt(lineStart - 1) != '\n' && buffer.charAt(lineStart - 1) != '\r') lineStart--;
        int lineEnd = offset;
        while (lineEnd < endOffset) {
            char c = buffer.charAt(lineEnd);
            if (c == '\n' || c == '\r' || (c == '<' && !startsWith(lineEnd, "<%") && looksLikeTagStart(lineEnd))) break;
            lineEnd++;
        }
        String line = buffer.subSequence(lineStart, lineEnd).toString();
        int jspEnd = line.indexOf("%>");
        if (jspEnd >= 0 && line.lastIndexOf("<%", jspEnd) < 0) line = line.substring(jspEnd + 2);
        line = EMBEDDED.matcher(line).replaceAll("").trim();
        bareLineStart = offset;
        bareLineEnd = lineEnd;
        bareLineIsCode = BARE_CODE.matcher(line).find() && !ENTITY_END.matcher(line).find();
        return bareLineIsCode;
    }

    private boolean containsLineBreak(int from, int to) {
        for (int i = from; i < to; i++) {
            char c = buffer.charAt(i);
            if (c == '\n' || c == '\r') return true;
        }
        return false;
    }

    private boolean isElStart(int offset) {
        return startsWith(offset, "${") || startsWith(offset, "#{");
    }

    /** EL 안의 맵 리터럴처럼 짝이 되는 '{'가 EL 시작이 아닌 경우. */
    private boolean closesElBrace(int offset) {
        int depth = 0;
        for (int i = offset - 1; i > 0; i--) {
            char c = buffer.charAt(i);
            if (c == '}') {
                depth++;
            } else if (c == '{') {
                if (isElStart(i - 1)) return false;
                if (depth == 0) return true;
                depth--;
            }
        }
        return false;
    }

    private boolean isPrefixedTagStart(int offset) {
        int i = offset + 1;
        if (i < endOffset && buffer.charAt(i) == '/') i++;
        int nameStart = i;
        while (i < endOffset && isCodeNamePart(buffer.charAt(i))) i++;
        return i > nameStart && i + 1 < endOffset && buffer.charAt(i) == ':' && isNameStart(buffer.charAt(i + 1));
    }

    /** script 안의 '<'가 태그인지. a<b 같은 비교식은 태그가 아니다. */
    private boolean isTagInScript(int offset) {
        if (!looksLikeTagStart(offset)) return false;
        if (isPrefixedTagStart(offset)) return true;
        if (charAt(offset + 1) == '/') return offset + 2 < endOffset && isNameStart(charAt(offset + 2));
        char previous = previousNonWhitespace(offset);
        return !isCodeNamePart(previous) && previous != ')' && previous != ']' && previous != '"' && previous != '\'';
    }

    private boolean isEscaped(int offset, int from) {
        int backslashes = 0;
        for (int i = offset - 1; i >= from && buffer.charAt(i) == '\\'; i--) backslashes++;
        return backslashes % 2 == 1;
    }

    private boolean looksLikeTagStart(int offset) {
        if (offset + 1 >= endOffset) return false;
        char c = charAt(offset + 1);
        return c == '/' || c == '!' || isNameStart(c);
    }

    private boolean isTagName(int offset) {
        char prev = previousNonWhitespace(offset);
        return prev == '<' || prev == '/';
    }

    private int quotedEnd(int offset, char quote) {
        for (int i = offset + 1; i < endOffset; i++) {
            if (buffer.charAt(i) == quote && !isEscaped(i, offset + 1)) return i + 1;
        }
        return endOffset;
    }

    private int quotedEndBeforeBoundary(int offset, char quote, String boundary) {
        for (int i = offset + 1; i < endOffset; i++) {
            char c = buffer.charAt(i);
            if (startsWithIgnoreCase(i, boundary)) return i;
            if (c == quote && !isEscaped(i, offset + 1)) return i + 1;
            if (quote != '`' && (c == '\n' || c == '\r')) return i;
        }
        return endOffset;
    }

    private int indexOfIgnoreCase(int from, String needle) {
        outer:
        for (int i = from; i <= endOffset - needle.length(); i++) {
            for (int j = 0; j < needle.length(); j++) {
                if (Character.toLowerCase(buffer.charAt(i + j)) != Character.toLowerCase(needle.charAt(j))) continue outer;
            }
            return i;
        }
        return -1;
    }

    private int runWhitespace(int offset) {
        int i = offset;
        while (i < endOffset && Character.isWhitespace(buffer.charAt(i))) i++;
        return i;
    }

    private int runName(int offset) {
        int i = offset;
        while (i < endOffset && isNamePart(buffer.charAt(i))) i++;
        return i;
    }

    private int runCodeName(int offset) {
        int i = offset;
        while (i < endOffset && isCodeNamePart(buffer.charAt(i))) i++;
        return i;
    }

    private int runCssName(int offset) {
        int i = offset;
        while (i < endOffset) {
            char c = buffer.charAt(i);
            if (!(isCodeNamePart(c) || c == '-' || c == '.' || c == '#' || c == '%' || c == '@')) break;
            i++;
        }
        return i;
    }

    private int runNumber(int offset) {
        boolean hex = startsWithIgnoreCase(offset, "0x");
        int i = offset;
        while (i < endOffset) {
            char c = buffer.charAt(i);
            boolean exponentSign = !hex && (c == '-' || c == '+') && i > offset
                    && Character.toLowerCase(buffer.charAt(i - 1)) == 'e'
                    && i + 1 < endOffset && Character.isDigit(buffer.charAt(i + 1));
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '_' || exponentSign)) break;
            i++;
        }
        return i;
    }

    private int runCssNumber(int offset) {
        int i = offset;
        while (i < endOffset) {
            char c = buffer.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '%')) break;
            i++;
        }
        return i;
    }

    private char previousNonWhitespace(int offset) {
        for (int i = offset - 1; i >= 0; i--) {
            char c = buffer.charAt(i);
            if (!Character.isWhitespace(c)) return c;
        }
        return '\0';
    }

    private char nextNonWhitespace(int offset) {
        for (int i = offset; i < endOffset; i++) {
            char c = buffer.charAt(i);
            if (!Character.isWhitespace(c)) return c;
        }
        return '\0';
    }

    private boolean isNameStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '$';
    }

    private boolean isCssNameStart(char c) {
        return isNameStart(c) || c == '.' || c == '#' || c == '@' || c == '-';
    }

    private boolean isNamePart(char c) {
        return isNameStart(c) || Character.isDigit(c) || c == ':' || c == '.' || c == '-';
    }

    private boolean isCodeNamePart(char c) {
        return isNameStart(c) || Character.isDigit(c);
    }

    private String slice(int from, int to) {
        return buffer.subSequence(from, to).toString();
    }

    private char charAt(int offset) {
        return buffer.charAt(offset);
    }
}
