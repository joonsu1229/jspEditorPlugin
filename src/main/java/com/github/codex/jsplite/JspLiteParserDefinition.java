package com.github.codex.jsplite;

import com.github.codex.jsplite.lexer.JspLiteLexer;
import com.github.codex.jsplite.lexer.JspLiteTokenTypes;
import com.intellij.lang.ASTNode;
import com.intellij.lang.ParserDefinition;
import com.intellij.lang.PsiBuilder;
import com.intellij.lang.PsiParser;
import com.intellij.openapi.project.Project;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.TokenSet;
import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.extapi.psi.PsiFileBase;
import org.jetbrains.annotations.NotNull;

public final class JspLiteParserDefinition implements ParserDefinition {
    /** 문법적 의미가 없는 토큰 묶음. */
    public static final IElementType CHUNK = new IElementType("JSP_LITE_CHUNK", JspLiteLanguage.INSTANCE);
    private static final int CHUNK_WINDOW = 8;
    private static final int CHUNK_MINIMUM = 64;
    private static final int CHUNK_AVERAGE = 128;
    private static final int CHUNK_LIMIT = 1024;
    private static final IFileElementType FILE = new IFileElementType(JspLiteLanguage.INSTANCE);
    private static final TokenSet WHITE_SPACES = TokenSet.create(JspLiteTokenTypes.WHITE_SPACE);
    private static final TokenSet COMMENTS = TokenSet.create(
            JspLiteTokenTypes.JSP_COMMENT,
            JspLiteTokenTypes.HTML_COMMENT,
            JspLiteTokenTypes.CODE_COMMENT
    );
    private static final TokenSet STRINGS = TokenSet.create(
            JspLiteTokenTypes.HTML_STRING,
            JspLiteTokenTypes.STRING
    );

    @Override
    public @NotNull JspLiteLexer createLexer(Project project) {
        return new JspLiteLexer();
    }

    @Override
    public @NotNull PsiParser createParser(Project project) {
        return (root, builder) -> {
            PsiBuilder.Marker marker = builder.mark();
            while (!builder.eof()) {
                parseChunk(builder);
            }
            marker.done(root);
            return builder.getTreeBuilt();
        };
    }

    /**
     * 토큰을 파일 바로 아래에 모두 늘어놓으면 IDE가 위치로 토큰을 찾을 때마다 처음부터 훑어 큰 파일에서 느려진다.
     * 묶음 경계를 개수가 아니라 주변 토큰 길이로 정해서, 한 곳을 고쳐도 뒤쪽 묶음은 그대로 재사용된다.
     */
    private static void parseChunk(PsiBuilder builder) {
        PsiBuilder.Marker chunk = builder.mark();
        int[] window = new int[CHUNK_WINDOW];
        for (int count = 0; !builder.eof() && count < CHUNK_LIMIT; count++) {
            int start = builder.getCurrentOffset();
            builder.advanceLexer();
            window[count % CHUNK_WINDOW] = builder.getCurrentOffset() - start;
            if (count < CHUNK_MINIMUM) continue;
            int hash = 0;
            for (int i = 1; i <= CHUNK_WINDOW; i++) hash = hash * 31 + window[(count + i) % CHUNK_WINDOW];
            if (Math.floorMod(hash * 0x9E3779B9 >>> 8, CHUNK_AVERAGE) == 0) break;
        }
        chunk.done(CHUNK);
    }

    @Override
    public @NotNull IFileElementType getFileNodeType() {
        return FILE;
    }

    @Override
    public @NotNull TokenSet getWhitespaceTokens() {
        return WHITE_SPACES;
    }

    @Override
    public @NotNull TokenSet getCommentTokens() {
        return COMMENTS;
    }

    @Override
    public @NotNull TokenSet getStringLiteralElements() {
        return STRINGS;
    }

    @Override
    public @NotNull PsiElement createElement(ASTNode node) {
        return new ASTWrapperPsiElement(node);
    }

    @Override
    public @NotNull PsiFile createFile(@NotNull FileViewProvider viewProvider) {
        return new PsiFileBase(viewProvider, JspLiteLanguage.INSTANCE) {
            @Override
            public @NotNull JspLiteFileType getFileType() {
                return JspLiteFileType.INSTANCE;
            }

            @Override
            public String toString() {
                return "JSP Lite file";
            }
        };
    }

    @Override
    public @NotNull SpaceRequirements spaceExistenceTypeBetweenTokens(ASTNode left, ASTNode right) {
        return SpaceRequirements.MAY;
    }
}
