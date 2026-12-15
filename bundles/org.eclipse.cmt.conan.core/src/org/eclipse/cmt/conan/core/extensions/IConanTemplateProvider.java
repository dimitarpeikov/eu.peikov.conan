package org.eclipse.cmt.conan.core.extensions;

import java.util.List;

/**
 * Extension point interface for contributing Conan snippets and templates.
 */
public interface IConanTemplateProvider {
    List<ConanSnippet> getSnippets();
}
