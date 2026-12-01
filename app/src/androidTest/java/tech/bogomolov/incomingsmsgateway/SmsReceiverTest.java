package tech.bogomolov.incomingsmsgateway;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Telephony;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;

@RunWith(AndroidJUnit4.class)
public class SmsReceiverTest {

    Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Before
    public void clearSharedPrefs() {
        SharedPreferences.Editor editor = this.getEditor();
        editor.clear();
        editor.commit();
    }

    @Test
    public void testEmptyConfig() {
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(0))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testSmsPassedToWebhookByWildcard() {
        this.setPhoneConfig(appContext, appContext.getString(R.string.asterisk));
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(1))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testSmsPassedToWebhookByNumber() {
        this.setPhoneConfig(appContext, this.getSender());
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(1))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testSmsNotPassedToWebhook() {
        this.setPhoneConfig(appContext, "wrongSender");
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(0))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testMultiplePdus() {
        this.setPhoneConfig(appContext, appContext.getString(R.string.asterisk));
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntentMultiPdus());

        Mockito.verify(receiver, Mockito.times(1))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testSmsPassedWhenFilterMatches() {
        // test PDU body is "Test"
        this.setFilterConfig(appContext.getString(R.string.asterisk), "Test");
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(1))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testSmsBlockedWhenFilterDoesNotMatch() {
        this.setFilterConfig(appContext.getString(R.string.asterisk), "NoSuchWord");
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(0))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testSmsBlockedWhenExcludeFilterMatches() {
        // negative lookahead excludes messages containing "Test"
        this.setFilterConfig(appContext.getString(R.string.asterisk), "(?s)^(?!.*Test)");
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(0))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testSmsPassedWhenExcludeFilterDoesNotMatch() {
        // negative lookahead excludes "Spam", which the body does not contain
        this.setFilterConfig(appContext.getString(R.string.asterisk), "(?s)^(?!.*Spam)");
        SmsBroadcastReceiver receiver = this.getSmsReceiver();
        receiver.onReceive(appContext, this.getIntent());

        Mockito.verify(receiver, Mockito.times(1))
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );
    }

    @Test
    public void testDispatchMatchingConfigsForInboxFallback() {
        this.setFilterConfig(appContext.getString(R.string.asterisk), "OTP");
        SmsBroadcastReceiver.WebHookDispatcher dispatcher =
                Mockito.mock(SmsBroadcastReceiver.WebHookDispatcher.class);

        SmsBroadcastReceiver.dispatchMatchingConfigs(
                appContext, "AX-IDFCFB-S", 0, "<#> 123456 is the OTP", 1700000000000L, dispatcher);

        Mockito.verify(dispatcher, Mockito.times(1))
                .dispatch(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.eq("AX-IDFCFB-S"),
                        Mockito.eq("undetected"),
                        Mockito.eq("<#> 123456 is the OTP"),
                        Mockito.eq(1700000000000L)
                );
    }

    private void setPhoneConfig(Context context, String phone) {
        SharedPreferences.Editor editor = this.getEditor();
        editor.putString(phone, "test");
        editor.commit();
    }

    private void setFilterConfig(String sender, String filter) {
        ForwardingConfig config = new ForwardingConfig(appContext);
        config.setSender(sender);
        config.setSmsFilter(filter);
        config.setUrl("test");
        config.setTemplate(ForwardingConfig.getDefaultJsonTemplate());
        config.setHeaders(ForwardingConfig.getDefaultJsonHeaders());
        config.save();
    }

    private SharedPreferences.Editor getEditor() {
        SharedPreferences sharedPref = appContext.getSharedPreferences(
                appContext.getString(R.string.key_phones_preference),
                Context.MODE_PRIVATE
        );
        return sharedPref.edit();
    }

    private Intent getIntent() {
        Intent intent = new Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION);
        intent.putExtra("pdus", this.getTestPdu());
        return intent;
    }

    private Intent getIntentMultiPdus() {
        Intent intent = new Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION);
        intent.putExtra("pdus", this.getTestMultiplePdu());
        return intent;
    }

    private SmsBroadcastReceiver getSmsReceiver() {
        SmsBroadcastReceiver receiver = Mockito.mock(SmsBroadcastReceiver.class);
        Mockito.doCallRealMethod()
                .when(receiver).onReceive(Mockito.any(Context.class), Mockito.any(Intent.class));
        Mockito.doNothing().when(receiver)
                .callWebHook(
                        Mockito.any(ForwardingConfig.class),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyString(),
                        Mockito.anyLong()
                );

        return receiver;
    }

    private String getSender() {
        return "+16505551111";
    }

    private byte[][] getTestPdu() {
        String pdu = "07914151551512f2040B916105551511f100006060605130308A04D4F29C0E";
        byte[][] pdus = new byte[1][];
        pdus[0] = hexToByteArray(pdu);

        return pdus;
    }

    private byte[][] getTestMultiplePdu() {
        String pdu = "07914151551512f2040B916105551511f100006060605130308A04D4F29C0E";

        byte[][] pdus = new byte[2][];
        pdus[0] = hexToByteArray(pdu);
        pdus[1] = hexToByteArray(pdu);

        return pdus;
    }

    private byte[] hexToByteArray(String hex) {
        hex = hex.length() % 2 != 0 ? "0" + hex : hex;

        byte[] b = new byte[hex.length() / 2];

        for (int i = 0; i < b.length; i++) {
            int index = i * 2;
            int v = Integer.parseInt(hex.substring(index, index + 2), 16);
            b[i] = (byte) v;
        }
        return b;
    }
}
