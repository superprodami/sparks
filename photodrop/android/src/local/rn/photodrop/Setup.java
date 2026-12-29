package local.rn.photodrop;
public class Setup extends Share {
  @Override protected void onCreate(android.os.Bundle b){
    test=getIntent().getStringExtra("test");
    String secret=getIntent().getStringExtra("pair");
    if(secret!=null)getSharedPreferences("local",0).edit().putString("secret",secret).commit();
    String mac=getIntent().getStringExtra("mac");
    if(mac!=null)getSharedPreferences("local",0).edit().putString("mac",mac).commit();
    super.onCreate(b);
    if(test==null)finish();
  }
}
