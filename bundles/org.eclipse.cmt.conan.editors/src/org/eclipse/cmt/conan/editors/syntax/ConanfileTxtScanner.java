package org.eclipse.cmt.conan.editors.syntax;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jface.text.TextAttribute;
import org.eclipse.jface.text.rules.EndOfLineRule;
import org.eclipse.jface.text.rules.IRule;
import org.eclipse.jface.text.rules.IToken;
import org.eclipse.jface.text.rules.IWordDetector;
import org.eclipse.jface.text.rules.RuleBasedScanner;
import org.eclipse.jface.text.rules.SingleLineRule;
import org.eclipse.jface.text.rules.Token;
import org.eclipse.jface.text.rules.WhitespaceRule;
import org.eclipse.jface.text.rules.WordRule;
import org.eclipse.swt.SWT;

public class ConanfileTxtScanner extends RuleBasedScanner {

    private static final String[] CONAN2_KEYWORDS = {
            "CMakeDeps", "CMakeToolchain", "MesonToolchain", "MesonDeps",
            "PkgConfigDeps", "AutotoolsToolchain", "AutotoolsDeps",
            "VirtualBuildEnv", "VirtualRunEnv", "MSBuildToolchain", "MSBuildDeps",
            "cmake_layout", "basic_layout", "vs_layout"
    };

    public ConanfileTxtScanner(ConanColorManager colorManager, boolean darkTheme) {
        IToken commentToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.COMMENT, darkTheme)));
        IToken sectionToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.SECTION, darkTheme), null, SWT.BOLD));
        IToken apiToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.CONAN_API, darkTheme), null, SWT.BOLD));
        IToken refToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.PACKAGE_REF, darkTheme)));
        // Null foreground inherits the active Eclipse light/dark editor text color automatically
        IToken defaultToken = new Token(new TextAttribute(null));

        List<IRule> rules = new ArrayList<>();
        rules.add(new EndOfLineRule("#", commentToken));
        rules.add(new SingleLineRule("[", "]", sectionToken));

        WordRule keywordRule = new WordRule(new IdentifierDetector(), defaultToken);
        for (String kw : CONAN2_KEYWORDS) {
            keywordRule.addWord(kw, apiToken);
        }
        rules.add(keywordRule);

        // Highlight package/version tokens containing '/'
        rules.add(scanner -> {
            int c = scanner.read();
            if (!isRefChar(c)) {
                scanner.unread();
                return Token.UNDEFINED;
            }
            StringBuilder sb = new StringBuilder();
            while (c != -1 && isRefChar(c)) {
                sb.append((char) c);
                c = scanner.read();
            }
            scanner.unread();
            String tokenStr = sb.toString();
            if (tokenStr.contains("/") && !tokenStr.startsWith("/")) {
                return refToken;
            }
            for (int i = 0; i < tokenStr.length(); i++) {
                scanner.unread();
            }
            return Token.UNDEFINED;
        });

        rules.add(new WhitespaceRule(Character::isWhitespace));
        setRules(rules.toArray(IRule[]::new));
        setDefaultReturnToken(defaultToken);
    }

    private static boolean isRefChar(int c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == '/' || c == '@' || c == '+' || c == '*';
    }

    private static final class IdentifierDetector implements IWordDetector {
        @Override
        public boolean isWordStart(char c) {
            return Character.isLetter(c) || c == '_';
        }

        @Override
        public boolean isWordPart(char c) {
            return Character.isLetterOrDigit(c) || c == '_';
        }
    }
}
