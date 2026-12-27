package tv.minimal.home;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

// Only one fixed file can be shared, and only by temporary URI grant.
public final class UpdateProvider extends ContentProvider {
    static final Uri URI=Uri.parse("content://tv.minimal.home.update/MinimalHome.apk");
    static final String MIME="application/vnd.android.package-archive";
    static File file(Context c){ return new File(c.getCacheDir(),"MinimalHome.apk"); }
    public boolean onCreate(){return true;}
    public String getType(Uri uri){return URI.equals(uri)?MIME:null;}
    public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        if(!URI.equals(uri)||!"r".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext()),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri uri,String[] fields,String s,String[] args,String order) {
        if(!URI.equals(uri))return null;
        if(fields==null)fields=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor c=new MatrixCursor(fields);
        MatrixCursor.RowBuilder row=c.newRow();
        File apk=file(getContext());
        for(String k:fields){
            if(OpenableColumns.SIZE.equals(k))row.add(apk.length());
            else if(OpenableColumns.DISPLAY_NAME.equals(k))row.add(apk.getName());
            else row.add(null);
        }
        return c;
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] args){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] args){throw new UnsupportedOperationException();}
}
