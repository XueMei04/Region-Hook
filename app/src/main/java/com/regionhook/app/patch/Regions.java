package com.regionhook.app.patch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Country → representative carrier, used for the optional region spoof. */
final class Regions {
    static final class Region {
        final String iso;
        final String operator;
        final String carrier;

        Region(String iso, String operator, String carrier) {
            this.iso = iso;
            this.operator = operator;
            this.carrier = carrier;
        }

        String mcc() { return operator.substring(0, 3); }

        String mnc() { return operator.substring(3); }

        String name(Locale locale) { return new Locale("", iso).getDisplayCountry(locale); }
    }

    // iso:mccmnc:carrier
    // 250 regions from Region Hook catalog (iso:mccmnc:carrier).
    private static final String TABLE =
            "ad:21303:Som, Mobiland;ae:42402:Etisalat;af:41201:AWCC;ag:344030:APUA;ai:365840:FLOW;al:27601:ONE;am:28301:Beeline;ao:63102:UNITEL;aq:90103:Iridium;ar:722010:Movistar;as:54411:Bluesky;at:23201:A1.net;au:50501:Telstra;aw:36301:SETAR;ax:24414:Ålcom;az:40001:Azercell;ba:21803:HT-ERONET;bb:342600:FLOW;bd:47001:Grameenphone;be:20601:Proximus;bf:61301:Telmob;bg:28401:A1 BG;bh:42601:Batelco;bi:64201:econet Leo;bj:61602:Moov;bl:34001:Orange;bm:35000:One;bn:52802:PCSB;bo:73601:Viva;bq:36278:Telbo;br:72402:TIM;bs:36439:BTC;bt:40211:B-Mobile;bv:24201:Telenor;bw:65201:Mascom;by:25701:A1;bz:70267:DigiCell;ca:302720:Rogers;cc:50501:Telstra;cd:63001:Vodacom;cf:62301:Moov;cg:62901:Airtel;ch:22801:Swisscom;ci:61202:Moov;ck:54801:Vodafone;cl:73001:entel;cm:62401:MTN Cameroon;cn:46000:China Mobile;co:732020:Tigo;cr:71201:Kölbi ICE;cu:36801:CUBACEL;cv:62501:CVMOVEL;cw:36268:Digicel;cx:50501:Telstra;cy:28001:Cytamobile-Vodafone;cz:23001:T-Mobile;de:26201:Telekom.de;dj:63801:Evatis;dk:23801:TDC;dm:366020:Digicel;do:37001:Altice;dz:60301:Mobilis;ec:74000:Movistar;ee:24801:Telia;eg:60201:Orange;eh:60401:IAM;er:65701:Eritel;es:21401:Vodafone;et:63601:MTN;fi:24403:DNA;fj:54201:Vodafone;fk:750001:Sure;fm:55001:FSMTC;fo:28801:Føroya Tele;fr:20801:Orange F;ga:62801:Libertis;gb:23430:EE;gd:352030:Digicel;ge:28201:Geocell;gf:34001:Orange;gg:23455:Sure Mobile;gh:62001:MTN;gi:26601:GibTel;gl:29001:tusass;gm:60701:Gamcel;gn:61101:Orange;gp:34001:Orange;gq:62701:Orange GQ;gr:20201:Cosmote;gs:23430:EE;gt:70401:Claro;gu:310032:IT&E Wireless;gw:63201:Guinetel;gy:73800:E-Networks;hk:45412:CMHK;hm:50501:Telstra;hn:708001:Claro;hr:21901:HT HR;ht:37202:Digicel;hu:21601:Yettel Hungary;id:51010:Telkomsel;ie:27201:Vodafone;il:42501:Partner;im:23436:Sure Mobile;in:405874:Jio;io:99501:FonePlus;iq:41800:Asia Cell;ir:43211:IR-TCI (Hamrah-e-Avval);is:27401:Síminn;it:22201:TIM;je:23450:JT;jm:33805:Digicel;jo:41601:zain JO;jp:44010:NTT DOCOMO;ke:63902:Safaricom;kg:43701:Beeline;kh:45601:Cellcard;ki:54501:Kiribati - ATH;km:65401:HURI;kn:356050:Digicel;kp:46705:Koryolink;kr:45008:KT;kw:41902:zain KW;ky:346001:Logic;kz:40101:Beeline;la:45701:LaoTel;lb:41501:Alfa;lc:358110:Flow;li:29501:Swisscom;lk:41301:SLTMobitel;lr:61801:Lonestar Cell MTN;ls:65101:Vodacom;lt:24601:Telia;lu:27001:POST;lv:24701:LMT;ly:60600:Libyana;ma:60400:Orange Morocco;mc:21210:Office des Telephones;md:25901:Orange;me:29701:One;mf:34001:Orange;mg:64601:Airtel;mh:55101:Marshall Islands National Telecommunications Authority (MINTA);mk:29401:Telekom.mk;ml:61001:Malitel;mm:41401:MPT;mn:42888:Unitel;mo:45500:SmarTone;mp:310110:IT&E Wireless;mq:34001:Orange;mr:60901:Mattel;ms:354860:Flow;mt:27801:Epic;mu:61701:my.t;mv:47201:Dhiraagu;mw:65001:TNM;mx:334020:Telcel;my:50219:CelcomDigi;mz:64301:mCel;na:64901:MTC;nc:54601:Mobilis;ne:61401:SahelCom;nf:50510:Norfolk Telecom;ng:62120:Airtel;ni:71021:Claro;nl:20416:Odido;no:24201:Telenor;np:42901:Namaste / NT Mobile / Sky Phone;nr:53602:Digicel;nu:55501:Telecom Niue;nz:53001:One NZ;om:42202:Omantel;pa:71401:Cable & Wireless;pe:71606:Movistar;pf:54705:Ora;pg:53701:bmobile;ph:51502:Globe;pk:41001:Jazz;pl:26001:Plus;pm:30801:Ameris;pn:53001:One NZ;pr:330110:Claro;ps:42505:Jawwal;pt:26801:Vodafone;pw:55201:PNCC;py:74401:VOX;qa:42701:Ooredoo;re:64700:Orange;ro:22601:Vodafone;rs:22001:Yettel;ru:25001:MTS;rw:63510:MTN;sa:42001:Al Jawal (STC );sb:54001:BREEZE;sc:63301:Cable & Wireless;sd:63401:Zain SD;se:24001:Telia;sg:52501:Singtel;sh:65801:Sure;si:29340:A1 SI;sj:24201:Telenor;sk:23101:Orange;sl:61901:Orange;sm:29201:PRIMA;sn:60801:Orange;so:63701:Telesom;sr:74602:Telesur;ss:65902:MTN;st:62601:CSTmovel;sv:70601:Claro;sx:36251:Telcell;sy:41701:Syriatel;sz:65310:MTN Eswatini;tc:376350:Flow;td:62201:Airtel;tf:64700:Orange Réunion;tg:61501:Togo Cell;th:52003:AIS;tj:43601:Tcell;tk:55401:Teletok;tl:51401:Telkomcel;tm:43802:TM-Cell;tn:60501:Orange;to:53901:U-Call;tr:28601:Turkcell;tt:37412:bmobile;tv:55301:TTC;tw:46692:Chunghwa Telecom;tz:64002:tiGO;ua:25501:Vodafone;ug:64101:Airtel;um:310260:T-Mobile;us:310260:T-Mobile;uy:74801:Antel;uz:43403:UzMobile;va:22201:TIM;vc:360050:Digicel;ve:73402:Digitel GSM;vg:348170:FLOW;vi:310120:T-Mobile;vn:45204:Viettel;vu:54100:AIL;wf:54301:Manuia;ws:54901:Digicel;xk:22101:Vala;ye:42101:SabaFon;yt:64700:Orange;za:65501:Vodacom;zm:64501:Airtel;zw:64801:Net*One";
    private static volatile List<Region> all;

    private Regions() { }

    static List<Region> all() {
        List<Region> cached = all;
        if (cached != null) return cached;
        List<Region> parsed = new ArrayList<>();
        for (String entry : TABLE.split(";")) {
            String[] parts = entry.split(":", 3);
            if (parts.length == 3) parsed.add(new Region(parts[0], parts[1], parts[2]));
        }
        all = Collections.unmodifiableList(parsed);
        return all;
    }

    static List<LocalizedChoice> countries(Locale locale) {
        List<LocalizedChoice> result = new ArrayList<>(all().size());
        for (Region region : all()) {
            result.add(new LocalizedChoice(region.iso, region.name(locale),
                    "en".equals(locale.getLanguage()) ? null : region.name(Locale.ENGLISH), null));
        }
        return LocalizedChoice.sorted(result, locale);
    }

    static Region find(String iso) {
        if (iso == null || iso.isEmpty()) return null;
        for (Region region : all()) if (region.iso.equals(iso)) return region;
        return null;
    }

    static String normalize(String iso) {
        String value = iso == null ? "" : iso.trim().toLowerCase(Locale.ROOT);
        return find(value) == null ? "" : value;
    }
}
