package dev.dbdesk;

import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeRegistry;
import com.intellij.openapi.util.io.ByteSequence;
import com.intellij.openapi.vfs.VirtualFile;
import javax.swing.Icon;
import java.nio.charset.StandardCharsets;

public final class SqliteFileType implements FileType {
    public static final SqliteFileType INSTANCE=new SqliteFileType();
    public String getName(){return "DB Desk SQLite";}
    public String getDescription(){return "SQLite database";}
    public String getDefaultExtension(){return "sqlite";}
    public Icon getIcon(){return Ui.icon("sqlite");}
    public boolean isBinary(){return true;}
    public static final class Detector implements FileTypeRegistry.FileTypeDetector {
        private static final byte[] HEADER="SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
        public int getDesiredContentPrefixLength(){return HEADER.length;}
        public FileType detect(VirtualFile file,ByteSequence bytes,CharSequence text){
            if(!file.isInLocalFileSystem() || bytes.length()<HEADER.length)return null;
            for(int i=0;i<HEADER.length;i++)if(bytes.byteAt(i)!=HEADER[i])return null;
            return INSTANCE;
        }
    }
}
