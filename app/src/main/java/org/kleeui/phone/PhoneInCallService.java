package org.kleeui.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.OutcomeReceiver;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.CallEndpoint;
import android.telecom.CallEndpointException;
import android.telecom.InCallService;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PhoneInCallService extends InCallService {
    static final String EXTRA_SHOW_KEYPAD = "org.kleeui.phone.SHOW_KEYPAD";
    private static final String ACTION_ANSWER = "org.kleeui.phone.ANSWER_CALL";
    private static final String ACTION_DECLINE = "org.kleeui.phone.DECLINE_CALL";
    private static final String ACTION_END = "org.kleeui.phone.END_CALL";
    private static final String INCOMING_CHANNEL = "incoming_calls";
    private static final String ONGOING_CHANNEL = "ongoing_calls";
    private static final int CALL_NOTIFICATION = 1;

    private static PhoneInCallService instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Runnable> listeners = new LinkedHashSet<>();
    private final Map<Call, String> callTokens = new LinkedHashMap<>();
    private final Runnable stopTone = this::stopTone;
    private Call playingTone;
    private Call notifiedCall;
    private boolean notifiedRinging;
    private List<CallEndpoint> endpoints = List.of();
    private boolean currentMuted;
    private NotificationManager notifications;

    private final Call.Callback callback = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) { update(); }

        @Override public void onDetailsChanged(Call call, Call.Details details) { update(); }

        @Override public void onParentChanged(Call call, Call parent) { update(); }

        @Override public void onCallDestroyed(Call call) { remove(call); }

        @Override public void onPostDialWait(Call call, String digits) {
            postDialCall = call;
            postDialDigits = digits;
            showInCall(false);
            update();
        }
    };
    private Call postDialCall;
    private String postDialDigits;

    static PhoneInCallService activeService() { return instance; }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        notifications = getSystemService(NotificationManager.class);
        NotificationChannel incoming = new NotificationChannel(INCOMING_CHANNEL,
                getString(R.string.incall_channel_incoming), NotificationManager.IMPORTANCE_HIGH);
        incoming.setSound(null, null);
        incoming.enableVibration(false);
        incoming.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        notifications.createNotificationChannel(incoming);
        NotificationChannel ongoing = new NotificationChannel(ONGOING_CHANNEL,
                getString(R.string.incall_channel_ongoing), NotificationManager.IMPORTANCE_LOW);
        ongoing.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        notifications.createNotificationChannel(ongoing);
    }

    @Override public void onCallAdded(Call call) {
        super.onCallAdded(call);
        boolean firstCall = primaryCall() == null;
        callTokens.put(call, UUID.randomUUID().toString());
        call.registerCallback(callback, main);
        Call.Details details = call.getDetails();
        if (firstCall && !ringing(call) && details != null
                && details.getCallDirection() == Call.Details.DIRECTION_OUTGOING) {
            showInCall(false);
        }
        update();
    }

    @Override public void onCallRemoved(Call call) {
        super.onCallRemoved(call);
        remove(call);
    }

    private void remove(Call call) {
        if (callTokens.remove(call) == null) return;
        call.unregisterCallback(callback);
        if (call == playingTone) stopTone();
        if (call == postDialCall) {
            postDialCall = null;
            postDialDigits = null;
        }
        update();
    }

    @Override public void onBringToForeground(boolean showDialpad) {
        if (primaryCall() != null) showInCall(showDialpad);
    }

    @Override public void onCallAudioStateChanged(CallAudioState audioState) { notifyListeners(); }

    @Override public void onCallEndpointChanged(CallEndpoint endpoint) { notifyListeners(); }

    @Override public void onMuteStateChanged(boolean muted) {
        currentMuted = muted;
        notifyListeners();
    }

    @Override public void onAvailableCallEndpointsChanged(List<CallEndpoint> availableEndpoints) {
        endpoints = new ArrayList<>(availableEndpoints);
        notifyListeners();
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        stopTone();
        for (Call call : callTokens.keySet()) call.unregisterCallback(callback);
        callTokens.clear();
        notifyListeners();
        listeners.clear();
        notifications.cancel(CALL_NOTIFICATION);
        super.onDestroy();
    }

    void addListener(Runnable listener) { listeners.add(listener); }

    void removeListener(Runnable listener) { listeners.remove(listener); }

    private void notifyListeners() {
        for (Runnable listener : new ArrayList<>(listeners)) listener.run();
    }

    private void update() {
        refreshNotification();
        notifyListeners();
    }

    Call primaryCall() {
        Call best = null;
        int bestPriority = 0;
        for (Call call : callTokens.keySet()) {
            if (call.getParent() != null) continue;
            int priority = priority(call);
            if (priority > bestPriority) {
                bestPriority = priority;
                best = call;
            }
        }
        return best;
    }

    Call secondaryCall(Call primary) {
        for (Call call : callTokens.keySet()) {
            if (call != primary && call.getParent() == null && priority(call) > 0) return call;
        }
        return null;
    }

    private static int priority(Call call) {
        int state = state(call);
        if (ringing(call)) return 6;
        if (state == Call.STATE_DIALING || state == Call.STATE_CONNECTING
                || state == Call.STATE_SELECT_PHONE_ACCOUNT) return 5;
        if (state == Call.STATE_ACTIVE) return 4;
        if (state == Call.STATE_HOLDING) return 2;
        if (state == Call.STATE_DISCONNECTING) return 1;
        if (state == Call.STATE_DISCONNECTED) return 0;
        return 3;
    }

    @SuppressWarnings("deprecation")
    static int state(Call call) { return call.getState(); }

    static boolean ringing(Call call) {
        if (state(call) == Call.STATE_RINGING) return true;
        return state(call) == Call.STATE_SIMULATED_RINGING;
    }

    static CharSequence number(Call call) {
        Call.Details details = call.getDetails();
        if (details == null || details.getHandlePresentation() != TelecomManager.PRESENTATION_ALLOWED) {
            return "";
        }
        Uri handle = details.getHandle();
        return handle == null ? "" : handle.getSchemeSpecificPart();
    }

    static CharSequence name(Context context, Call call) {
        Call.Details details = call.getDetails();
        if (details != null) {
            if (details.hasProperty(Call.Details.PROPERTY_CONFERENCE)) {
                return context.getString(R.string.incall_conference);
            }
            if (details.getHandlePresentation() == TelecomManager.PRESENTATION_ALLOWED
                    && !TextUtils.isEmpty(details.getContactDisplayName())) {
                return details.getContactDisplayName();
            }
            if (details.getCallerDisplayNamePresentation() == TelecomManager.PRESENTATION_ALLOWED
                    && !TextUtils.isEmpty(details.getCallerDisplayName())) {
                return details.getCallerDisplayName();
            }
        }
        CharSequence number = number(call);
        return TextUtils.isEmpty(number) ? context.getString(R.string.incall_unknown) : number;
    }

    void answer(Call call) {
        if (callTokens.containsKey(call) && ringing(call)) call.answer(VideoProfile.STATE_AUDIO_ONLY);
    }

    void end(Call call) {
        if (!callTokens.containsKey(call)) return;
        if (ringing(call)) {
            call.reject(false, null);
        } else if (state(call) != Call.STATE_DISCONNECTED && state(call) != Call.STATE_DISCONNECTING) {
            call.disconnect();
        }
    }

    void toggleHold(Call call) {
        if (!callTokens.containsKey(call)) return;
        if (state(call) == Call.STATE_HOLDING) call.unhold();
        else if (state(call) == Call.STATE_ACTIVE && call.getDetails() != null
                && call.getDetails().can(Call.Details.CAPABILITY_HOLD)) call.hold();
    }

    void playTone(Call call, char digit) {
        if (!callTokens.containsKey(call) || state(call) != Call.STATE_ACTIVE) return;
        stopTone();
        playingTone = call;
        call.playDtmfTone(digit);
        main.postDelayed(stopTone, 160);
    }

    private void stopTone() {
        main.removeCallbacks(stopTone);
        if (playingTone == null) return;
        playingTone.stopDtmfTone();
        playingTone = null;
    }

    String postDialDigits(Call call) { return postDialCall == call ? postDialDigits : null; }

    void continuePostDial(Call call, boolean continueCall) {
        if (postDialCall != call || !callTokens.containsKey(call)) return;
        postDialCall = null;
        postDialDigits = null;
        call.postDialContinue(continueCall);
    }

    @SuppressWarnings("deprecation")
    boolean muted() {
        if (Build.VERSION.SDK_INT >= 34) return currentMuted;
        CallAudioState audio = getCallAudioState();
        return audio != null && audio.isMuted();
    }

    static final class AudioRoute {
        final CallEndpoint endpoint;
        final int legacyRoute;
        final CharSequence label;
        final boolean selected;

        AudioRoute(CallEndpoint endpoint, int legacyRoute, CharSequence label, boolean selected) {
            this.endpoint = endpoint;
            this.legacyRoute = legacyRoute;
            this.label = label;
            this.selected = selected;
        }

        boolean isSpeaker() {
            return endpoint == null ? legacyRoute == CallAudioState.ROUTE_SPEAKER
                    : endpoint.getEndpointType() == CallEndpoint.TYPE_SPEAKER;
        }
    }

    @SuppressWarnings("deprecation")
    List<AudioRoute> audioRoutes() {
        List<AudioRoute> routes = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 34 && !endpoints.isEmpty()) {
            CallEndpoint current = getCurrentCallEndpoint();
            for (CallEndpoint endpoint : endpoints) {
                boolean selected = current != null && current.getIdentifier().equals(endpoint.getIdentifier());
                routes.add(new AudioRoute(endpoint, 0, endpoint.getEndpointName(), selected));
            }
            return routes;
        }
        if (Build.VERSION.SDK_INT >= 34) return routes;
        CallAudioState audio = getCallAudioState();
        if (audio == null) return routes;
        addRoute(routes, audio, CallAudioState.ROUTE_EARPIECE, R.string.incall_earpiece);
        addRoute(routes, audio, CallAudioState.ROUTE_SPEAKER, R.string.incall_speaker);
        addRoute(routes, audio, CallAudioState.ROUTE_WIRED_HEADSET, R.string.incall_headset);
        addRoute(routes, audio, CallAudioState.ROUTE_BLUETOOTH, R.string.incall_bluetooth);
        return routes;
    }

    private void addRoute(List<AudioRoute> routes, CallAudioState audio, int route, int label) {
        if ((audio.getSupportedRouteMask() & route) != 0) {
            routes.add(new AudioRoute(null, route, getText(label), audio.getRoute() == route));
        }
    }

    @SuppressWarnings("deprecation")
    void selectAudioRoute(AudioRoute route) {
        if (Build.VERSION.SDK_INT >= 34 && route.endpoint != null) {
            requestCallEndpointChange(route.endpoint, getMainExecutor(), new OutcomeReceiver<Void, CallEndpointException>() {
                @Override public void onResult(Void unused) { notifyListeners(); }

                @Override public void onError(CallEndpointException error) { notifyListeners(); }
            });
        } else if (Build.VERSION.SDK_INT < 34) {
            setAudioRoute(route.legacyRoute);
        }
    }

    private Intent inCallIntent() {
        return new Intent(this, InCallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    private void showInCall(boolean showKeypad) {
        startActivity(inCallIntent().putExtra(EXTRA_SHOW_KEYPAD, showKeypad));
    }

    private Uri callUri(Call call) {
        return Uri.fromParts("klee-call", callTokens.get(call), null);
    }

    private PendingIntent endIntent(Call call, boolean incoming) {
        Intent intent = new Intent(this, NotificationAction.class)
                .setAction(incoming ? ACTION_DECLINE : ACTION_END).setData(callUri(call));
        return PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    void handleAnswerIntent(Intent intent) {
        if (intent == null || !ACTION_ANSWER.equals(intent.getAction())) return;
        Call call = callForToken(intent.getData());
        intent.setAction(null).setData(null);
        if (call != null) answer(call);
    }

    private Call callForToken(Uri data) {
        if (data == null || !"klee-call".equals(data.getScheme())) return null;
        String token = data.getSchemeSpecificPart();
        for (Map.Entry<Call, String> entry : callTokens.entrySet()) {
            if (entry.getValue().equals(token)) return entry.getKey();
        }
        return null;
    }

    private void refreshNotification() {
        Call call = primaryCall();
        if (call == null) {
            if (notifiedCall != null) notifications.cancel(CALL_NOTIFICATION);
            notifiedCall = null;
            notifiedRinging = false;
            return;
        }
        boolean incoming = ringing(call);
        boolean newRingingCall = incoming && (call != notifiedCall || !notifiedRinging);
        String channel = incoming ? INCOMING_CHANNEL : ONGOING_CHANNEL;
        int status = incoming ? R.string.incall_incoming : R.string.incall_channel_ongoing;
        PendingIntent open = PendingIntent.getActivity(this, 0, inCallIntent(), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent end = endIntent(call, incoming);
        CharSequence title = name(this, call);
        Notification publicVersion = new Notification.Builder(this, channel)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(getText(status))
                .setCategory(Notification.CATEGORY_CALL)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        Notification.Builder builder = new Notification.Builder(this, channel)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(title)
                .setContentText(getText(status))
                .setContentIntent(open)
                .setCategory(Notification.CATEGORY_CALL)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setOngoing(true)
                .setOnlyAlertOnce(!newRingingCall);
        PendingIntent answer = incoming ? PendingIntent.getActivity(this, 0,
                inCallIntent().setAction(ACTION_ANSWER).setData(callUri(call)), PendingIntent.FLAG_IMMUTABLE) : null;
        boolean fullScreen = incoming && (Build.VERSION.SDK_INT < 34 || notifications.canUseFullScreenIntent());
        if (fullScreen) builder.setFullScreenIntent(open, true);
        if (fullScreen && Build.VERSION.SDK_INT >= 31) {
            Person caller = new Person.Builder().setName(title).setImportant(true).build();
            builder.setStyle(Notification.CallStyle.forIncomingCall(caller, end, answer));
        } else {
            if (incoming) {
                builder.addAction(new Notification.Action.Builder(null, getText(R.string.incall_answer), answer).build());
            }
            builder.addAction(new Notification.Action.Builder(null,
                    getText(incoming ? R.string.incall_decline : R.string.incall_end), end).build());
        }
        if (!incoming && call.getDetails() != null && call.getDetails().getConnectTimeMillis() > 0) {
            builder.setWhen(call.getDetails().getConnectTimeMillis()).setUsesChronometer(true).setShowWhen(true);
        }
        if (notifiedCall != null && incoming != notifiedRinging) notifications.cancel(CALL_NOTIFICATION);
        notifications.notify(CALL_NOTIFICATION, builder.build());
        notifiedCall = call;
        notifiedRinging = incoming;
    }

    public static final class NotificationAction extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            PhoneInCallService service = activeService();
            if (service == null) return;
            Call call = service.callForToken(intent.getData());
            if (call == null) return;
            if (ringing(call) ? ACTION_DECLINE.equals(intent.getAction()) : ACTION_END.equals(intent.getAction())) {
                service.end(call);
            }
        }
    }
}
