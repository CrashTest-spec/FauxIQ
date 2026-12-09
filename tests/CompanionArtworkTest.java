package au.local.foxtellive;

public final class CompanionArtworkTest {
    public static void main(String[] args) {
        String nine = "https://imageresizer.static9.net.au/lx1XIWcrYZRtnfJOqvxNn9CshDI=/768x0/"
            + "https%3A%2F%2Fvms-tv-images-prod.s3-ap-southeast-2.amazonaws.com%2F2024%2F09%2F630608%2F9nine-1.png";
        String ten = "https://10.com.au/ip/s3/2024/07/10/33f7c16e8ba1628d52844cb45b8eac4f-1326074.png";
        String sbs = "https://image.pr.sbsod.com/b073959a-a63e-5b6a-a05a-157d615a4b8c";
        String abc = "https://cdn.iview.abc.net.au/thumbs/256/ABC_Entertains.png";
        String kayo = "https://image.discovery.indazn.com/jp/v3/linear-channel/none/Logo_LTV_103068"
            + "/fill/none/top/none/80/512/512/png/image?brand=kayo";
        expect(nine, CompanionCatalogue.channelArtwork(nine));
        expect("", CompanionCatalogue.channelArtwork(nine.replace("vms-tv-images-prod.s3-ap-southeast-2.amazonaws.com", "elsewhere.test")));
        expect(ten + "?image-profile=logo", CompanionCatalogue.channelArtwork(ten + "?image-profile=logo"));
        expect(ten, CompanionCatalogue.channelArtwork(ten + "?image-profile=logo&token=private"));
        expect(sbs, CompanionCatalogue.channelArtwork(sbs));
        expect(abc, CompanionCatalogue.channelArtwork(abc));
        expect(kayo, CompanionCatalogue.channelArtwork(kayo));
        expect("", CompanionCatalogue.channelArtwork(sbs.replace("https://", "https://account@")));
        expect("", CompanionCatalogue.channelArtwork(sbs.replace(".com", ".com:8443")));
        expect("", CompanionCatalogue.artwork(nine));
        expect("", CompanionCatalogue.artwork(sbs));
        System.out.println("PASS: browser companion channel logo sources and privacy filtering");
    }

    private static void expect(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but received " + actual);
    }
}
