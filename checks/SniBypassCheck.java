package io.gecklip.browser;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

public final class SniBypassCheck {
    private static byte[] buildClientHello(String host) {
        byte[] hostBytes = host.getBytes(StandardCharsets.US_ASCII);
        ByteArrayOutputStream sniExt = new ByteArrayOutputStream();
        int nameEntryLen = 1 + 2 + hostBytes.length;
        int extPayloadLen = 2 + nameEntryLen;
        // Extension header: type=0x0000 (SNI)
        sniExt.write(0x00); sniExt.write(0x00);
        sniExt.write((extPayloadLen >>> 8) & 0xFF); sniExt.write(extPayloadLen & 0xFF);
        // server_name_list length
        sniExt.write((nameEntryLen >>> 8) & 0xFF); sniExt.write(nameEntryLen & 0xFF);
        // host_name (0) + length + host
        sniExt.write(0x00);
        sniExt.write((hostBytes.length >>> 8) & 0xFF); sniExt.write(hostBytes.length & 0xFF);
        sniExt.write(hostBytes, 0, hostBytes.length);

        // Add another dummy extension (supported_versions) after SNI
        sniExt.write(0x00); sniExt.write(0x2b);
        sniExt.write(0x00); sniExt.write(0x03);
        sniExt.write(0x02); sniExt.write(0x03); sniExt.write(0x04);
        byte[] exts = sniExt.toByteArray();

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        // legacy_version TLS 1.2
        body.write(0x03); body.write(0x03);
        // 32 bytes random
        for (int i = 0; i < 32; i++) body.write(i);
        // session_id (4 bytes)
        body.write(4); body.write(1); body.write(2); body.write(3); body.write(4);
        // cipher_suites (2 suites = 4 bytes)
        body.write(0x00); body.write(0x04);
        body.write(0x13); body.write(0x01);
        body.write(0x13); body.write(0x02);
        // compression_methods (1 byte = null)
        body.write(0x01); body.write(0x00);
        // extensions
        body.write((exts.length >>> 8) & 0xFF); body.write(exts.length & 0xFF);
        body.write(exts, 0, exts.length);
        byte[] hsBody = body.toByteArray();

        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(0x01); // ClientHello
        payload.write((hsBody.length >>> 16) & 0xFF);
        payload.write((hsBody.length >>> 8) & 0xFF);
        payload.write(hsBody.length & 0xFF);
        payload.write(hsBody, 0, hsBody.length);
        byte[] pl = payload.toByteArray();

        ByteArrayOutputStream record = new ByteArrayOutputStream();
        record.write(0x16); record.write(0x03); record.write(0x01);
        record.write((pl.length >>> 8) & 0xFF); record.write(pl.length & 0xFF);
        record.write(pl, 0, pl.length);
        return record.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        String host = "example-blocked.org";
        byte[] record = buildClientHello(host);
        int recLen = SniPacketCodec.tlsHandshakeRecordLength(record, record.length);
        assert recLen == record.length - 5 : "Expected full TLS record length";

        int[] sni = SniPacketCodec.findSniHostRange(record, 5, recLen);
        assert sni != null : "SNI range should be detected";
        String found = new String(record, 5 + sni[0], sni[1] - sni[0], StandardCharsets.US_ASCII);
        assert host.equals(found) : "Expected SNI " + host + ", got " + found;

        List<byte[]> frames = SniPacketCodec.splitClientHelloRecord(record, record.length);
        assert frames != null && frames.size() == 3 : "Expected 3 split TLS records";

        ByteArrayOutputStream reassembled = new ByteArrayOutputStream();
        for (byte[] frame : frames) {
            int flen = SniPacketCodec.tlsHandshakeRecordLength(frame, frame.length);
            assert flen == frame.length - 5 : "Invalid split TLS header";
            String chunkText = new String(frame, 5, flen, StandardCharsets.ISO_8859_1);
            assert !chunkText.contains(host) : "Split frame must not contain full SNI hostname";
            reassembled.write(frame, 5, flen);
        }
        byte[] origPayload = Arrays.copyOfRange(record, 5, record.length);
        assert Arrays.equals(origPayload, reassembled.toByteArray()) : "Reassembled ClientHello mismatch";

        // Non-TLS data must not be split
        byte[] http = "GET / HTTP/1.1\r\nHost: example.com\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        assert SniPacketCodec.splitClientHelloRecord(http, http.length) == null;

        // DNS query encode & compressed response decode
        byte[] query = SniPacketCodec.encodeDnsQuery("example.com", SniPacketCodec.DNS_TYPE_A);
        assert query != null && query.length == 29;
        ByteArrayOutputStream dnsResp = new ByteArrayOutputStream();
        // Header: ID=0, Flags=0x8180 (QR=1,RD=1,RA=1,RCODE=0), QD=1, AN=1, NS=0, AR=0
        dnsResp.write(new byte[]{0x00, 0x00, (byte) 0x81, (byte) 0x80, 0, 1, 0, 1, 0, 0, 0, 0});
        // Question copy (bytes 12..end of query)
        dnsResp.write(query, 12, query.length - 12);
        // Answer: pointer to offset 12 (0xC0 0x0C), TYPE=A(1), CLASS=IN(1), TTL=120, RDLEN=4, IP=93.184.216.34
        dnsResp.write(new byte[]{(byte) 0xC0, 0x0C, 0, 1, 0, 1, 0, 0, 0, 120, 0, 4, 93, (byte) 184, (byte) 216, 34});
        SniPacketCodec.DnsAnswer ans = SniPacketCodec.parseDnsResponse(dnsResp.toByteArray());
        assert ans.rcode == 0 : "Expected rcode 0";
        assert ans.addresses.size() == 1;
        assert "93.184.216.34".equals(InetAddress.getByAddress(ans.addresses.get(0)).getHostAddress());
        assert ans.minTtlSeconds == 120;

        // CNAME + A chain
        ByteArrayOutputStream cnameResp = new ByteArrayOutputStream();
        cnameResp.write(new byte[]{0x00, 0x00, (byte) 0x81, (byte) 0x80, 0, 1, 0, 2, 0, 0, 0, 0});
        cnameResp.write(query, 12, query.length - 12);
        // Answer 1: example.com CNAME alias.example.com (TTL=300)
        byte[] cnameData = new byte[]{5, 'a', 'l', 'i', 'a', 's', (byte) 0xC0, 0x0C};
        cnameResp.write(new byte[]{(byte) 0xC0, 0x0C, 0, 5, 0, 1, 0, 0, 1, 44, 0, (byte) cnameData.length});
        cnameResp.write(cnameData);
        // Answer 2: pointer to alias.example.com A 1.2.3.4 (TTL=45)
        int aliasOff = 12 + (query.length - 12) + 12;
        cnameResp.write(new byte[]{(byte) 0xC0, (byte) aliasOff, 0, 1, 0, 1, 0, 0, 0, 45, 0, 4, 1, 2, 3, 4});
        SniPacketCodec.DnsAnswer cnameAns = SniPacketCodec.parseDnsResponse(cnameResp.toByteArray());
        assert cnameAns.rcode == 0 && cnameAns.addresses.size() == 1;
        assert "1.2.3.4".equals(InetAddress.getByAddress(cnameAns.addresses.get(0)).getHostAddress());
        assert cnameAns.minTtlSeconds == 45;

        // AAAA response
        byte[] aaaaQuery = SniPacketCodec.encodeDnsQuery("example.com", SniPacketCodec.DNS_TYPE_AAAA);
        ByteArrayOutputStream aaaaResp = new ByteArrayOutputStream();
        aaaaResp.write(new byte[]{0x00, 0x00, (byte) 0x81, (byte) 0x80, 0, 1, 0, 1, 0, 0, 0, 0});
        aaaaResp.write(aaaaQuery, 12, aaaaQuery.length - 12);
        byte[] v6Bytes = InetAddress.getByName("2606:4700:4700::1111").getAddress();
        aaaaResp.write(new byte[]{(byte) 0xC0, 0x0C, 0, 28, 0, 1, 0, 0, 0, 90, 0, 16});
        aaaaResp.write(v6Bytes);
        SniPacketCodec.DnsAnswer aaaaAns = SniPacketCodec.parseDnsResponse(aaaaResp.toByteArray());
        assert aaaaAns.rcode == 0 && aaaaAns.addresses.size() == 1;
        assert Arrays.equals(v6Bytes, aaaaAns.addresses.get(0));
        assert aaaaAns.minTtlSeconds == 90;

        // NXDOMAIN (rcode = 3)
        byte[] nxResp = new byte[]{0x00, 0x00, (byte) 0x81, (byte) 0x83, 0, 1, 0, 0, 0, 0, 0, 0};
        SniPacketCodec.DnsAnswer nxAns = SniPacketCodec.parseDnsResponse(nxResp);
        assert nxAns.rcode == 3 && nxAns.addresses.isEmpty();

        // Truncated packets return rcode = -1
        assert SniPacketCodec.parseDnsResponse(new byte[]{0, 1, 2}).rcode == -1;
        byte[] truncatedAn = Arrays.copyOf(dnsResp.toByteArray(), dnsResp.size() - 2);
        assert SniPacketCodec.parseDnsResponse(truncatedAn).rcode == -1;

        // IDN punycode encoding
        byte[] idnQuery = SniPacketCodec.encodeDnsQuery("한글.kr", SniPacketCodec.DNS_TYPE_A);
        assert idnQuery != null;
        String idnText = new String(idnQuery, 12, idnQuery.length - 16, StandardCharsets.ISO_8859_1);
        assert idnText.contains("xn--bj0bj06e") : "Expected punycode in DNS query";

        // SSRF public IP validation
        assert SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("1.1.1.1"));
        assert SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("93.184.216.34"));
        assert SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("2606:4700:4700::1111"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("0.1.2.3"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("127.0.0.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("::ffff:127.0.0.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("10.0.0.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("172.16.0.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("192.168.1.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("100.64.0.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("169.254.169.254"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("224.0.0.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("240.0.0.1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("::1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("fc00::1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("fd00::1"));
        assert !SniPacketCodec.isPublicRoutableAddress(InetAddress.getByName("fe80::1"));

        System.out.println("SNI bypass codec and SSRF checks passed");
    }
}
