package github.ryf5584.wxruntime.core;

/**
 * Host-side declarations of the imported runtime's Rust bridge.
 *
 * The shipped libwad_core registers its natives by name from JNI_OnLoad, so every method
 * its builds know about must exist here with the exact signature. This list is the union
 * of 1.1.0 (110), 2.0.2 (202) and 2.4.0 (240), so an imported sample can register its
 * subset. The 2.4.0 bridge adds login-channel selection and channel policy entry points.
 */
public final class RustCore {
    private RustCore() { }
    public static native String Ii0l0lIOIlilO1i1llo1i0O0l(String str);
    public static native String i011o0o1ol1oOii1lilllioo(String str, String str2, int i);
    public static native String i0O1l0iO1o0l1iO0o1ilO(String str, String str2, boolean z);
    public static native String i0OoliO0io100Oil0loo0o00(String str, String str2);
    public static native String i0oo0i11ilO1o0O1il10i0iO(String str);
    public static native String i1010l011o1i0Oi1ii00oloo(String str, String str2, String str3, String str4);
    public static native String i10Ol1O01ol1lo0101oo0O1o(String str);
    public static native String i1O0o1ilO0o1i0lOo1il0O(String str, String str2);
    public static native String i1ii0l1o1i0Olol010o0O0O0(String str, String str2, boolean z);
    public static native String i1o0Ol1i0oO1l0iO01l0oO(String str, String str2);
    public static native String iOoioi1il01lOl0i0100oOOo();
    public static native String iOoo0ooooii0iOoillli01l0(String str, String str2, String str3, String str4, String str5);
    public static native String ii00iioliO0lllllO1Oli1lo(String str);
    public static native String ii01i0iOloili01OoO0oi1OO();
    public static native String iiiioOi1iol0ioi0o11oO1l1(String str, int i, int i2);
    public static native String il1O0iOo0l1O0iOl1i1O0o0l(String str);
    public static native String ilO1l1olOioO10l1iOl1ilOl();
    public static native String iliOoioOi01Oio1i0OlioOo1(String str);
    public static native String io1O011io0OloOOOOloolO1O();
    public static native String ioliiOiiliO0iOoillillilO(String str, String str2);
    public static native String l00O0OOOii010llOl1O10o1o();
    public static native String l00OOlioilioo01o0i100ioi(String str, String str2);
    public static native String l0i1O0l1i0O1l0i0O1l0i0O();
    public static native String l0i1O0l1i0O1l0i0O1p0l1c(String str);
    public static native String l1O0i1Ol0iO1l0o1iO0l1iO0(String str);
    public static native String lOOl110O1O11lO100ooo0ill(String str, String str2);
    public static native String ll0O1i100iioOOOiliOo010l(String str);
    public static native String ll1oOo1o0olOo1ool01lii0l();
    public static native String llOlOiii1li1oOl0illli11o(String str, String str2);
    public static native String llil0o10ilo0il0ol1O10iO0(String str, String str2, String str3);
    public static native String lllliO0oi1ll1oOlooOO011l(int i);
    public static native String loO100iO1ioolOl1Olol0ioo(String str);
    public static native String loOO0loioilool00loiioO1O(String str, String str2);
    public static native String loOOi1liOllO0iioo1lo1loi(String str, String str2, String str3, String str4);
    public static native String loi11Ooool00oolli1lOiOlO(String str);
    public static native String o001o01O01oOlo1o110liOO1();
    public static native String o00iiOioO11O11ll1o1ool0i(String str);
    public static native String o01lOi0Ol0i1Oo1l0O1li0Oo(String str);
    public static native String o0O011Oi0lio1O01oO1OOl1O(String str);
    public static native String o0O1i0lOo1il0O1i0o1ilO(String str, String str2);
    public static native String o0OOio0o1o0o010i0l1Ool(String str, String str2, String str3, String str4, long j);
    public static native String o0Ol1O1i1iiOl0l0OOl1ilo0(String str, String str2, String str3);
    public static native String o0Ol1iOi1l0O01lOoi1l0iO(String str);
    public static native String o0Ol1iOo1l0O0i1Ool1i0Ool(String str);
    public static native String o0Oloo0ii01o111100O0OOoO(String str);
    public static native String o0i1ilO0oO10l1iO0l1oO0i1(String str);
    public static native String o0i1l0O1i0lO1o0l1iO0l1Oo(String str, String str2);
    public static native String o0iO11O10iO1oi01o0lOoO(String str, String str2, String str3, long j);
    public static native String o0iO1O0l1iol0O1oOl1i0O1o(String str);
    public static native String o0l1llOOllio0o11l1l0ioio(String str);
    public static native String o0lOi1O0l1Ooi01l0O0li1Ol(String str);
    public static native String o0lo1iO0O1l1iO0o1l0iO1Ol(String str);
    public static native String o1O0l1OoOoi0l1OoiO00l0i1(String str, String str2, String str3, String str4, String str5, String str6);
    public static native String o1O0l1iO0l1Oo0i1l0O1i0lO(String str, String str2);
    public static native String o1OlOi0l0O1li0Oo01lOi0O1(String str);
    public static native String o1Oo0l1i0OolO1i0oi1O0l1o(String str);
    public static native String o1i0l0O1l0i0O1l0i0O1l0i(String str);
    public static native String o1i0lOllioi0lO1looO10001(String str, String str2, int i, int i2);
    public static native String o1iO0l1o0Oli01iO0l1oO(String str, String str2);
    public static native String o1iOl0i1OlO0l1iOoi10Ool1(String str);
    public static native String o1iOl1O0ol1i0OoO1l0i1O0l(String str);
    public static native String o1l0OiO0l1iO1o0O1l0iO1l0(String str);
    public static native String o1l0OoOoi0l1OoiO00l0i1O(String str, String str2, String str3, String str4, boolean z);
    public static native String o1oi11lo11li1O100OiiiiO0(String str);
    public static native String oO001iilioOOOo0lOlOOOli0(String str);
    public static native String oO0l1iO0l1Ooi01l0O0li1Oo(int i);
    public static native String oO1i0l0oO1il01i0oO1l0i(String str, boolean z);
    public static native String oOl01lOi0O1li0Oo1l0iO1O0(String str);
    public static native String oOl0i1O0oi1l0O1oO0l1iO1o(String str);
    public static native String oOl1i1OlO0oi10Ool1O0i1Ol(String str);
    public static native String oOo00Ollo00ooiOlilOiiO0O(String str);
    public static native String oOoO0lioi0o0ioiOOl1l00il(String str, String str2);
    public static native String oi01looO1i0olO0i1l00O1o0(String str, String str2, String str3, String str4, String str5, String str6);
    public static native String oi10o0iooi01ll1li0o0o0ll();
    public static native String oioio0ool10ol0O00ii0i1Ol(String str);
    public static native String ol0l0lil1O1o0oOll001i1lo(String str);
    public static native String olOo0ioOoo1llO0i0OOOi0o0(String str);
    public static native String olOoilo0i0l1Ooio0l0O1i0(String str, String str2, String str3, boolean z);
    public static native String oo1lO0i1Oo0l1iO0Ol1iO1ol(String str);
    public static native String oo1o0OllliOiooi0iOOolllo(String str);
    public static native String recentWindowPage(String str, int i, int i2);
}
