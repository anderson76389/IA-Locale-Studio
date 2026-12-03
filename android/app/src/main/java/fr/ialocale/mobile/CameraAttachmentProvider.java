package fr.ialocale.mobile;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Grant-only access to the single temporary photograph chosen by the user. */
public final class CameraAttachmentProvider extends ContentProvider {
    static boolean validName(String name){return name!=null&&name.matches("capture-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.jpg");}
    static File directory(Context context){return new File(context.getCacheDir(),"camera-attachments");}
    static Uri uri(Context context,File file){
        if(!validName(file.getName()))throw new SecurityException("Nom de photo interdit");
        return new Uri.Builder().scheme("content").authority(context.getPackageName()+".camera").appendPath(file.getName()).build();
    }
    @Override public boolean onCreate(){return true;}
    private File file(Uri uri){
        if(!getContext().getPackageName().concat(".camera").equals(uri.getAuthority())||uri.getPathSegments().size()!=1||!validName(uri.getLastPathSegment()))
            throw new SecurityException("URI de photo interdite");
        try{
            File folder=directory(getContext()).getCanonicalFile();
            File f=new File(folder,uri.getLastPathSegment()).getCanonicalFile();
            if(!folder.equals(f.getParentFile())||!f.isFile())throw new SecurityException("Photo temporaire absente");
            return f;
        }catch(IOException e){throw new SecurityException("Chemin de photo invalide",e);}
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!"r".equals(mode)&&!"w".equals(mode)&&!"wt".equals(mode)&&!"rw".equals(mode)&&!"rwt".equals(mode))
            throw new SecurityException("Mode interdit");
        return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.parseMode(mode));
    }
    @Override public String getType(Uri uri){file(uri);return "image/jpeg";}
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){
        File f=file(uri);String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(cols);Object[] row=new Object[cols.length];
        for(int i=0;i<cols.length;i++){
            if(OpenableColumns.DISPLAY_NAME.equals(cols[i]))row[i]=f.getName();
            else if(OpenableColumns.SIZE.equals(cols[i]))row[i]=f.length();
        }
        cursor.addRow(row);return cursor;
    }
    @Override public Uri insert(Uri uri,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues v,String selection,String[] args){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException();}
}
