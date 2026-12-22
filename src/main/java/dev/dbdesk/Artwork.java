package dev.dbdesk;

import com.intellij.openapi.extensions.ExtensionPointName;
import javax.swing.Icon;

public interface Artwork {
    ExtensionPointName<Artwork> EP=ExtensionPointName.create("dev.dbdesk.artwork");
    Icon icon(String key);
}
