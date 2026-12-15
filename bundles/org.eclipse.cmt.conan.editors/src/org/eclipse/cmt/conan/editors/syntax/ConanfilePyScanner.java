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

public class ConanfilePyScanner extends RuleBasedScanner {

    private static final String[] PYTHON_KEYWORDS = {
            "and", "as", "assert", "break", "class", "continue", "def", "del", "elif", "else",
            "except", "False", "finally", "for", "from", "global", "if", "import", "in", "is",
            "lambda", "None", "not", "or", "pass", "raise", "return", "True", "try", "while", "with", "yield", "self"
    };

    private static final String[] CONAN2_SYMBOLS = {
            "ConanFile", "CMake", "CMakeToolchain", "CMakeDeps", "cmake_layout", "basic_layout",
            "Meson", "MesonToolchain", "PkgConfigDeps", "Autotools", "AutotoolsToolchain",
            "VirtualBuildEnv", "VirtualRunEnv", "check_min_cppstd", "copy", "get", "patch",
            "requires", "tool_requires", "test_requires", "build_requirements", "requirements",
            "layout", "generate", "build", "package", "package_info", "validate", "config_options",
            "configure", "export_sources", "exports_sources", "settings", "options", "default_options",
            "generators", "package_type", "cpp_info"
    };

    public ConanfilePyScanner(ConanColorManager colorManager, boolean darkTheme) {
        IToken commentToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.COMMENT, darkTheme)));
        IToken stringToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.STRING, darkTheme)));
        IToken keywordToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.KEYWORD, darkTheme), null, SWT.BOLD));
        IToken apiToken = new Token(new TextAttribute(colorManager.getColor(ConanColorManager.Role.CONAN_API, darkTheme), null, SWT.BOLD));
        // Null foreground inherits the active Eclipse light/dark editor text color automatically
        IToken defaultToken = new Token(new TextAttribute(null));

        List<IRule> rules = new ArrayList<>();
        rules.add(new EndOfLineRule("#", commentToken));
        rules.add(new SingleLineRule("\"", "\"", stringToken, '\\'));
        rules.add(new SingleLineRule("'", "'", stringToken, '\\'));

        WordRule wordRule = new WordRule(new PyWordDetector(), defaultToken);
        for (String kw : PYTHON_KEYWORDS) {
            wordRule.addWord(kw, keywordToken);
        }
        for (String sym : CONAN2_SYMBOLS) {
            wordRule.addWord(sym, apiToken);
        }
        rules.add(wordRule);
        rules.add(new WhitespaceRule(Character::isWhitespace));

        setRules(rules.toArray(IRule[]::new));
        setDefaultReturnToken(defaultToken);
    }

    private static final class PyWordDetector implements IWordDetector {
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
