using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Net.NetworkInformation;
using System.Threading;
using System.Security.Cryptography;
using System.Runtime.InteropServices.WindowsRuntime;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Devices.Radios;
using Windows.Networking.Sockets;
using Windows.Security.Cryptography.Core;
using Windows.Storage.Streams;
using System.Collections.Specialized;
using System.Threading.Tasks;

class Receiver {
 static string root=AppDomain.CurrentDomain.BaseDirectory;
 static CryptographicKey key;
 static RfcommServiceProvider provider;
 static StreamSocketListener listener;
 static int busy;
 static void Log(string msg){File.AppendAllText(Path.Combine(root,"status.log"),DateTime.Now+" "+msg+Environment.NewLine);}
 static byte[] RandomBytes(int n){var b=new byte[n];using(var rng=RandomNumberGenerator.Create())rng.GetBytes(b);return b;}
 static byte[] Read(Stream s,int count){
   var b=new byte[count];int offset=0;
   while(offset<count){int n=s.Read(b,offset,count-offset);if(n==0)throw new EndOfStreamException();offset+=n;}
   return b;
 }
 static void Send(Stream s,byte[] b){s.Write(b,0,b.Length);s.Flush();}
 static byte[] Seal(byte[] plain,byte[] aad){
   var iv=RandomBytes(12);
   var r=CryptographicEngine.EncryptAndAuthenticate(key,plain.AsBuffer(),iv.AsBuffer(),aad.AsBuffer());
   return iv.Concat(r.EncryptedData.ToArray()).Concat(r.AuthenticationTag.ToArray()).ToArray();
 }
 static byte[] Open(byte[] frame,byte[] aad){
   return CryptographicEngine.DecryptAndAuthenticate(key,frame.AsBuffer(12,frame.Length-28),frame.AsBuffer(0,12),frame.AsBuffer(frame.Length-16,16),aad.AsBuffer()).ToArray();
 }
 static IPAddress Wifi(){
   return NetworkInterface.GetAllNetworkInterfaces().Where(n=>n.NetworkInterfaceType==NetworkInterfaceType.Wireless80211 && n.OperationalStatus==OperationalStatus.Up && n.Name=="WLAN")
     .SelectMany(n=>n.GetIPProperties().UnicastAddresses).Select(x=>x.Address).FirstOrDefault(x=>x.AddressFamily==AddressFamily.InterNetwork);
 }
 // Clipboard bitmaps carry no EXIF, so apply the camera orientation to the pixels.
 static BitmapSource Upright(BitmapFrame frame){
   int o=1;
   try{
     var meta=frame.Metadata as BitmapMetadata;
     object v=meta==null?null:meta.GetQuery("System.Photo.Orientation");
     if(v!=null)o=Convert.ToInt32(v);
   }catch(Exception e){Log("Orientation unreadable: "+e.Message);}
   if(o<2||o>8)return frame;
   var group=new TransformGroup();
   if(o==2||o==4||o==5||o==7)group.Children.Add(new ScaleTransform(-1,1));
   int angle=(o==3||o==4)?180:(o==6||o==7)?90:(o==5||o==8)?270:0;
   if(angle!=0)group.Children.Add(new RotateTransform(angle));
   return new TransformedBitmap(frame,group);
 }
 static void Put(byte[] data){
   var files=new StringCollection(); BitmapSource bitmap=null;
   using(var reader=new BinaryReader(new MemoryStream(data))){
     int count=IPAddress.NetworkToHostOrder(reader.ReadInt32());
     if(count<1||count>100)throw new InvalidDataException();
     string folder=Path.Combine(root,"Images");Directory.CreateDirectory(folder);
     for(int i=0;i<count;i++){
       int kind=reader.ReadByte();
       string ext=new[]{"jpg","png","webp","gif","heic","bmp","avif","heif"}[kind];
       int len=IPAddress.NetworkToHostOrder(reader.ReadInt32());
       if(len<=0||len>reader.BaseStream.Length-reader.BaseStream.Position)throw new InvalidDataException();
       byte[] img=reader.ReadBytes(len);
       if(count==1){
         try{
           var frame=BitmapFrame.Create(new MemoryStream(img),BitmapCreateOptions.PreservePixelFormat,BitmapCacheOption.OnLoad);
           bitmap=new FormatConvertedBitmap(kind==0?Upright(frame):frame,PixelFormats.Bgr32,null,0);
         }catch(Exception e){bitmap=null;Log("Image decode failed, file only: "+e.Message);}
       }
       string path=Path.Combine(folder,DateTime.Now.ToString("yyyyMMdd-HHmmss-fff")+"-"+i+"."+ext);
       File.WriteAllBytes(path,img);files.Add(path);
     }
   }
   var clip=new DataObject();clip.SetFileDropList(files);
   if(bitmap!=null)clip.SetImage(bitmap);
   Clipboard.SetDataObject(clip,true);
 }
 static void Receive(StreamSocket socket){
   using(socket)
   using(var timeout=new Timer(_=>socket.Dispose(),null,12000,Timeout.Infinite))
   using(var input=socket.InputStream.AsStreamForRead())
   using(var output=socket.OutputStream.AsStreamForWrite()){
     var nonce=Read(input,16);
     var challenge=RandomBytes(16);
     var ip=Wifi();TcpListener server=null;TcpClient client=null;
     try{
       int port=0;
       if(ip!=null){server=new TcpListener(ip,0);server.Start(1);port=((IPEndPoint)server.LocalEndpoint).Port;}
       Send(output,Seal(challenge.Concat((ip??IPAddress.Any).GetAddressBytes()).Concat(new[]{(byte)(port>>8),(byte)port}).ToArray(),nonce));
       var mode=Open(Read(input,29),challenge)[0];
       timeout.Change(240000,Timeout.Infinite);
       Stream src=input;
       if(mode==1){
         // The Bluetooth message can overtake the final TCP handshake packet.
         for(int i=0;server!=null&&!server.Pending()&&i<100;i++)Thread.Sleep(50);
         if(server==null||!server.Pending())throw new IOException("TCP not connected");
         client=server.AcceptTcpClient();client.ReceiveTimeout=15000;src=client.GetStream();
       }
       if(server!=null)server.Stop();
       int length=IPAddress.NetworkToHostOrder(BitConverter.ToInt32(Read(src,4),0));
       if(length<32||length>104857628)throw new InvalidDataException();
       byte[] plain=Open(Read(src,length),challenge.Concat(new byte[]{1}).ToArray());
       Exception failure=null;
       var t=new Thread(()=>{try{Put(plain);}catch(Exception e){failure=e;}});
       t.SetApartmentState(ApartmentState.STA);t.Start();t.Join();
       if(failure!=null)throw failure;
       Log((mode==1?"WiFi":"Bluetooth")+" clipboard OK "+plain.Length);
       Send(output,Seal(new byte[]{1},challenge.Concat(new byte[]{2}).ToArray()));
     }finally{if(client!=null)client.Close();if(server!=null)server.Stop();}
   }
 }
 static void OnConnection(StreamSocketListener s,StreamSocketListenerConnectionReceivedEventArgs e){
   var socket=e.Socket;
   if(Interlocked.Exchange(ref busy,1)!=0){socket.Dispose();return;}
   Task.Run(()=>{try{Receive(socket);}catch(Exception ex){Log(ex.ToString());}finally{Interlocked.Exchange(ref busy,0);}});
 }
 static bool BluetoothOn(){
   try{
     var a=BluetoothAdapter.GetDefaultAsync().AsTask().Result;
     if(a==null)return false;
     var r=a.GetRadioAsync().AsTask().Result;
     return r!=null&&r.State==RadioState.On;
   }catch(Exception){return false;}
 }
 static void StartService(){
   provider=RfcommServiceProvider.CreateAsync(RfcommServiceId.FromUuid(new Guid("7ce771fe-ef87-43c5-86e3-87fb05ec003e"))).AsTask().Result;
   listener=new StreamSocketListener();listener.ConnectionReceived+=OnConnection;
   listener.BindServiceNameAsync(provider.ServiceId.AsString(),SocketProtectionLevel.PlainSocket).AsTask().Wait();
   provider.StartAdvertising(listener,false);
 }
 static void StopService(){
   try{if(provider!=null)provider.StopAdvertising();}catch(Exception){}
   try{if(listener!=null)listener.Dispose();}catch(Exception){}
   provider=null;listener=null;
 }
 static void Main(){
   bool first;
   using(var m=new Mutex(true,@"Local\PhotoDropReceiver",out first)){
     if(!first)return;
     var bytes=ProtectedData.Unprotect(File.ReadAllBytes(Path.Combine(root,"pair.bin")),null,DataProtectionScope.CurrentUser);
     key=SymmetricKeyAlgorithmProvider.OpenAlgorithm(SymmetricAlgorithmNames.AesGcm).CreateSymmetricKey(bytes.AsBuffer());
     // The RFCOMM registration does not survive Bluetooth off/on or sleep, so watch for both.
     bool running=false,restart=false;
     var last=DateTime.UtcNow;
     while(true){
       bool on=BluetoothOn();
       var now=DateTime.UtcNow;
       if(running&&(!on||(now-last).TotalSeconds>30))restart=true;
       last=now;
       if(restart&&Volatile.Read(ref busy)==0){
         StopService();running=false;restart=false;
         Log(on?"Woke up, restarting":"Bluetooth off, waiting");
       }
       if(on&&!running){
         try{StartService();running=true;Log("Ready");}
         catch(Exception ex){Log("Start failed: "+ex.GetBaseException().Message);StopService();Thread.Sleep(10000);last=DateTime.UtcNow;}
       }
       Thread.Sleep(2000);
     }
   }
 }
}
