package com.obddroid.features.copilot.ui;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.airbnb.lottie.LottieAnimationView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;

import com.obddroid.BuildConfig;
import com.obddroid.R;
import com.obddroid.features.copilot.CoPilotFeature;
import com.obddroid.features.copilot.data.CoPilotAnswerReport;
import com.obddroid.features.copilot.data.ChatMessage;
import com.obddroid.features.copilot.data.CoPilotCallback;
import com.obddroid.features.copilot.data.CoPilotConsent;
import com.obddroid.features.copilot.data.CoPilotController;
import com.obddroid.features.copilot.data.CoPilotReportSender;
import com.obddroid.features.copilot.data.CoPilotReportTarget;
import com.obddroid.features.copilot.data.CoPilotTtsManager;
import com.obddroid.features.copilot.ui.ChatMessageAdapter;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.noties.markwon.Markwon;

public class CoPilotActivity extends AppCompatActivity {

    public static final String EXTRA_INITIAL_MESSAGE = "extra_initial_message";
    private static final int REQUEST_RECORD_AUDIO_PERMISSION = 200;
    /** A tool confirmation left unanswered this long is a no. */
    private static final long TOOL_CONFIRM_TIMEOUT_MINUTES = 5;

    /** The open dialog asking the user to confirm a CoPilot tool, if any (UI thread only). */
    private AlertDialog toolConfirmDialog;

    private LottieAnimationView aiAvatar;
    private TextView copilotStatus;
    private TextInputEditText messageInput;
    private FloatingActionButton sendButton;
    private FloatingActionButton voiceButton;
    private RecyclerView chatRecyclerView;
    private LinearLayout typingIndicator;
    private FrameLayout loadingOverlay;
    private TextView loadingText;
    private ChipGroup suggestionChips;

    private ChatMessageAdapter chatAdapter;
    private CoPilotController copilotController;
    private CoPilotTtsManager ttsManager;
    private Markwon markwon;
    private SpeechRecognizer speechRecognizer;
    private SharedPreferences preferences;
    private boolean isListening = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (CoPilotFeature.finishIfNotBuilt(this)) {
            return;
        }
        setContentView(R.layout.activity_copilot);

        // Set navigation bar color to match footer
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setNavigationBarColor(androidx.core.content.ContextCompat.getColor(this, R.color.background_secondary));
        }

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle("CoPilot AI Assistant");
        }

        copilotController = CoPilotController.getInstance();
        ttsManager = CoPilotTtsManager.getInstance(this);
        preferences = PreferenceManager.getDefaultSharedPreferences(this);

        // Initialize Markwon for markdown rendering
        markwon = Markwon.create(this);

        // Configure TTS from settings
        boolean ttsEnabled = preferences.getBoolean("copilot_tts_enabled", true);
        ttsManager.setEnabled(ttsEnabled);

        initializeViews();
        setupRecyclerView();
        setupListeners();
        setupSpeechRecognizer();
        updateStatus();
        showWelcomeMessage();

        // The initial message (e.g. fault code analysis) waits for consent: nothing goes to OpenAI before
        withPrivacyConsent(this::sendInitialMessage);
    }

    private void sendInitialMessage() {
        String initialMessage = getIntent().getStringExtra(EXTRA_INITIAL_MESSAGE);
        if (initialMessage != null && !initialMessage.isEmpty()) {
            messageInput.setText(initialMessage);
            sendMessage();
        }
    }

    /** Runs onAccepted at once if the user has accepted the privacy dialog, else after they accept it. */
    private void withPrivacyConsent(Runnable onAccepted) {
        if (CoPilotConsent.isAcknowledged(this)) {
            onAccepted.run();
            return;
        }

        new AlertDialog.Builder(this)
            .setTitle("CoPilot AI Assistant - First Use")
            .setMessage("Welcome to CoPilot!\n\n" +
                "CoPilot uses OpenAI's GPT-4 to help you:\n" +
                "• Analyze diagnostic scan results\n" +
                "• Explain fault codes in plain language\n" +
                "• Provide repair recommendations\n" +
                "• Answer automotive questions\n\n" +
                "Privacy & Data:\n" +
                "• Your messages are sent to OpenAI, and with your next message your latest scan report " +
                "(VIN, fault codes, sensor values)\n" +
                "• Conversations and the scan reports sent with them are kept in your OpenAI account " +
                "for context continuity\n" +
                "• No data is routed through OBD-Droid servers\n" +
                "• Deleting a conversation (Settings → Conversation History) also deletes its scan reports " +
                "from your OpenAI account\n" +
                "• Your OpenAI API key is required (configure in Settings)\n\n" +
                "By using CoPilot, you acknowledge that scan data will be processed by OpenAI's API.")
            .setCancelable(false)
            .setPositiveButton("I Understand - Continue", (dialog, which) -> {
                CoPilotConsent.acknowledge(this);
                dialog.dismiss();
                onAccepted.run();
            })
            .setNegativeButton("Cancel", (dialog, which) -> {
                dialog.dismiss();
                Toast.makeText(this, "CoPilot requires your consent to proceed", Toast.LENGTH_LONG).show();
                finish();
            })
            .show();
    }

    private void initializeViews() {
        aiAvatar = findViewById(R.id.ai_avatar);
        copilotStatus = findViewById(R.id.copilot_status);
        messageInput = findViewById(R.id.message_input);
        sendButton = findViewById(R.id.send_button);
        voiceButton = findViewById(R.id.voice_button);
        chatRecyclerView = findViewById(R.id.chat_recycler_view);
        typingIndicator = findViewById(R.id.typing_indicator);
        loadingOverlay = findViewById(R.id.loading_overlay);
        loadingText = findViewById(R.id.loading_text);
        suggestionChips = findViewById(R.id.suggestion_chips);
    }

    private void setupRecyclerView() {
        chatAdapter = new ChatMessageAdapter(markwon);
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        chatRecyclerView.setLayoutManager(layoutManager);
        chatRecyclerView.setAdapter(chatAdapter);

        // Setup speaker button click listener for TTS
        chatAdapter.setSpeakerClickListener((message, speakerButton) -> {
            playResponseAudio(message.getContent(), speakerButton);
        });

        chatAdapter.setReportClickListener(this::showReportDialog);
    }

    /**
     * Report a CoPilot answer (Play AI-generated content policy, review P-4). The user picks a reason
     * and can add a comment. Builds with a report endpoint post the report from inside the app and
     * confirm it; otherwise, or when posting fails, the report opens in the user's mail app (or the
     * share sheet in a debug build with no report address). The answer is marked Reported only once
     * the endpoint has accepted it: the app cannot tell whether a mail was really sent.
     */
    private void showReportDialog(ChatMessage answer, ChatMessage question, int position) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_copilot_report, null);
        RadioGroup reasonGroup = view.findViewById(R.id.copilot_report_reasons);
        EditText noteInput = view.findViewById(R.id.copilot_report_note);
        TextView messageView = view.findViewById(R.id.copilot_report_message);
        String endpoint = CoPilotReportTarget.endpoint();
        boolean inApp = !endpoint.isEmpty();
        messageView.setText(inApp ? R.string.copilot_report_message_in_app : R.string.copilot_report_message);
        String[] labels = getResources().getStringArray(R.array.copilot_report_reasons);
        CoPilotAnswerReport.Reason[] reasons = CoPilotAnswerReport.Reason.values();
        for (int i = 0; i < reasons.length && i < labels.length; i++) {
            RadioButton button = new RadioButton(this);
            button.setId(View.generateViewId());
            button.setTag(reasons[i]);
            button.setText(labels[i]);
            reasonGroup.addView(button);
            if (i == 0) {
                reasonGroup.check(button.getId());
            }
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.copilot_report_title)
                .setView(view)
                .setPositiveButton(inApp ? R.string.copilot_report_send_now : R.string.copilot_report_send,
                        (dialog, which) -> {
                    View checked = reasonGroup.findViewById(reasonGroup.getCheckedRadioButtonId());
                    CoPilotAnswerReport.Reason reason = checked != null
                            ? (CoPilotAnswerReport.Reason) checked.getTag()
                            : CoPilotAnswerReport.Reason.OTHER;
                    CoPilotAnswerReport report = new CoPilotAnswerReport(reason,
                            noteInput.getText().toString(), answer.getContent(),
                            question != null ? question.getContent() : null, answer.getTimestamp());
                    if (inApp) {
                        postReport(endpoint, report, position);
                    } else {
                        openReportInMailApp(report);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Posts the report off the main thread, then confirms it or offers the mail fallback. */
    private void postReport(String endpoint, CoPilotAnswerReport report, int position) {
        Toast.makeText(this, R.string.copilot_report_sending, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean sent = CoPilotReportSender.post(endpoint, report, BuildConfig.VERSION_NAME);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (sent) {
                    chatAdapter.markReported(position);
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.copilot_report_sent_title)
                            .setMessage(R.string.copilot_report_sent)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.copilot_report_failed_title)
                            .setMessage(R.string.copilot_report_failed)
                            .setPositiveButton(R.string.copilot_report_send_by_mail,
                                    (dialog, which) -> openReportInMailApp(report))
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                }
            });
        }, "copilot-report").start();
    }

    /**
     * Opens the report in a mail app addressed to the build's report address, with subject and body
     * in the mailto: URI, or in the share sheet when the build has no address (debug builds only).
     */
    private void openReportInMailApp(CoPilotAnswerReport report) {
        String address = CoPilotReportTarget.email();
        Intent intent;
        if (!address.isEmpty()) {
            intent = new Intent(Intent.ACTION_SENDTO, Uri.parse(report.mailto(address, BuildConfig.VERSION_NAME)));
        } else {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_SUBJECT, report.subject());
            share.putExtra(Intent.EXTRA_TEXT, report.body(BuildConfig.VERSION_NAME));
            intent = Intent.createChooser(share, getString(R.string.copilot_report_chooser));
        }
        try {
            startActivity(intent);
            Toast.makeText(this, R.string.copilot_report_finish_in_mail, Toast.LENGTH_LONG).show();
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.copilot_report_no_app, Toast.LENGTH_LONG).show();
        }
    }

    private void setupListeners() {
        sendButton.setOnClickListener(v -> sendMessage());

        voiceButton.setOnClickListener(v -> toggleVoiceInput());

        messageInput.setOnEditorActionListener((v, actionId, event) -> {
            sendMessage();
            return true;
        });

        // Setup suggestion chip listeners
        for (int i = 0; i < suggestionChips.getChildCount(); i++) {
            View child = suggestionChips.getChildAt(i);
            if (child instanceof Chip) {
                Chip chip = (Chip) child;
                chip.setOnClickListener(v -> {
                    messageInput.setText(chip.getText());
                    sendMessage();
                });
            }
        }
    }

    private void setupSpeechRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    copilotStatus.setText("Listening...");
                }

                @Override
                public void onBeginningOfSpeech() {
                    // Voice detected
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                    // Audio level changed (could animate avatar here)
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                    copilotStatus.setText("Processing...");
                }

                @Override
                public void onError(int error) {
                    isListening = false;
                    voiceButton.setImageResource(android.R.drawable.ic_btn_speak_now);
                    updateStatus();
                    Toast.makeText(CoPilotActivity.this, "Voice recognition error", Toast.LENGTH_SHORT).show();
                }

                @Override
                public void onResults(Bundle results) {
                    isListening = false;
                    voiceButton.setImageResource(android.R.drawable.ic_btn_speak_now);
                    updateStatus();

                    ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) {
                        String recognizedText = matches.get(0);
                        messageInput.setText(recognizedText);
                        sendMessage();
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });
        }
    }

    private void toggleVoiceInput() {
        if (speechRecognizer == null) {
            Toast.makeText(this, "Voice recognition not available", Toast.LENGTH_SHORT).show();
            return;
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO_PERMISSION);
            return;
        }

        if (isListening) {
            speechRecognizer.stopListening();
            isListening = false;
            voiceButton.setImageResource(android.R.drawable.ic_btn_speak_now);
        } else {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE,
                    getPackageName());
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);

            speechRecognizer.startListening(intent);
            isListening = true;
            voiceButton.setImageResource(android.R.drawable.ic_notification_clear_all);
            animateAvatar(true);
        }
    }

    private void updateStatus() {
        copilotStatus.setText("Ready to assist with diagnostics");
    }

    private void showWelcomeMessage() {
        ChatMessage welcomeMsg = new ChatMessage(
                "Hello! I'm your AI diagnostic assistant. I can help you:\n\n" +
                "• Explain scan results and fault codes\n" +
                "• Provide repair recommendations\n" +
                "• Answer questions about your vehicle\n" +
                "• Guide you through diagnostics\n\n" +
                "How can I help you today?",
                false,
                System.currentTimeMillis()
        );
        chatAdapter.addMessage(welcomeMsg);
    }

    private void sendMessage() {
        String message = messageInput.getText().toString().trim();

        if (TextUtils.isEmpty(message)) {
            return;
        }

        // Add user message to chat
        ChatMessage userMsg = new ChatMessage(message, true, System.currentTimeMillis());
        chatAdapter.addMessage(userMsg);

        // Clear input
        messageInput.setText("");

        // Show typing indicator
        showTypingIndicator(true);
        animateAvatar(true);

        // Send to CoPilot
        copilotController.sendUserMessage(message, new CoPilotCallback() {
            @Override
            public void onResponse(String response) {
                runOnUiThread(() -> {
                    showTypingIndicator(false);
                    animateAvatar(false);

                    ChatMessage aiMsg = ChatMessage.aiAnswer(response, System.currentTimeMillis());
                    chatAdapter.addMessage(aiMsg);

                    // Scroll to bottom
                    chatRecyclerView.smoothScrollToPosition(chatAdapter.getItemCount() - 1);

                    // Auto-play TTS if enabled
                    boolean autoPlay = preferences.getBoolean("copilot_tts_auto_play", true);
                    if (autoPlay && ttsManager.isEnabled()) {
                        playResponseAudio(response, null);
                    }
                });
            }

            @Override
            public boolean confirmTool(String toolName, String confirmMessage) {
                return askToConfirmTool(confirmMessage);
            }

            @Override
            public void onError(String errorMessage) {
                runOnUiThread(() -> {
                    showTypingIndicator(false);
                    animateAvatar(false);

                    Toast.makeText(CoPilotActivity.this,
                            "Error: " + errorMessage,
                            Toast.LENGTH_LONG).show();

                    ChatMessage errorMsg = new ChatMessage(
                            "I apologize, but I encountered an error: " + errorMessage +
                            "\n\nPlease check your internet connection and OpenAI API key in settings.",
                            false,
                            System.currentTimeMillis()
                    );
                    chatAdapter.addMessage(errorMsg);

                    chatRecyclerView.smoothScrollToPosition(chatAdapter.getItemCount() - 1);
                });
            }
        });
    }

    /**
     * Show the app's own dialog for a CoPilot tool that needs the user's word (clearing DTCs)
     * and wait for the answer. Called on the CoPilot worker thread, never the UI thread.
     * Only the confirm button is a yes: Cancel, Back, leaving the screen or the timeout are a no.
     */
    private boolean askToConfirmTool(String confirmMessage) {
        CountDownLatch answered = new CountDownLatch(1);
        AtomicBoolean confirmed = new AtomicBoolean(false);
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                answered.countDown();
                return;
            }
            toolConfirmDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.copilot_confirm_tool_title)
                .setMessage(confirmMessage)
                .setPositiveButton(R.string.copilot_confirm_tool_allow, (dialog, which) -> confirmed.set(true))
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(dialog -> {
                    toolConfirmDialog = null;
                    answered.countDown();
                })
                .show();
        });
        try {
            if (!answered.await(TOOL_CONFIRM_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                runOnUiThread(this::dismissToolConfirmDialog);
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            runOnUiThread(this::dismissToolConfirmDialog);
            return false;
        }
        return confirmed.get();
    }

    private void dismissToolConfirmDialog() {
        if (toolConfirmDialog != null) {
            toolConfirmDialog.dismiss();
        }
    }

    private void showTypingIndicator(boolean show) {
        typingIndicator.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void animateAvatar(boolean active) {
        if (aiAvatar != null) {
            if (active) {
                aiAvatar.setSpeed(1.5f);
                aiAvatar.playAnimation();
            } else {
                aiAvatar.setSpeed(1.0f);
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_RECORD_AUDIO_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                toggleVoiceInput();
            } else {
                Toast.makeText(this, "Microphone permission required for voice input",
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    /**
     * Plays audio for an AI response using TTS.
     */
    private void playResponseAudio(String text, ImageButton speakerButton) {
        if (!ttsManager.isEnabled()) {
            Toast.makeText(this, "Voice responses are disabled in settings", Toast.LENGTH_SHORT).show();
            return;
        }

        // Stop any currently playing audio
        ttsManager.stopPlayback();

        // Update status
        copilotStatus.setText("Speaking...");

        // Animate avatar faster during speech
        animateAvatar(true);

        ttsManager.speak(text, new CoPilotTtsManager.TtsCallback() {
            @Override
            public void onTtsStart() {
                runOnUiThread(() -> {
                    if (speakerButton != null) {
                        speakerButton.setImageResource(android.R.drawable.ic_media_pause);
                    }
                });
            }

            @Override
            public void onTtsComplete() {
                runOnUiThread(() -> {
                    copilotStatus.setText("Ready to assist with diagnostics");
                    animateAvatar(false);
                    if (speakerButton != null) {
                        speakerButton.setImageResource(android.R.drawable.ic_lock_silent_mode_off);
                    }
                });
            }

            @Override
            public void onTtsError(String error) {
                runOnUiThread(() -> {
                    copilotStatus.setText("Ready to assist with diagnostics");
                    animateAvatar(false);
                    if (speakerButton != null) {
                        speakerButton.setImageResource(android.R.drawable.ic_lock_silent_mode_off);
                    }
                    Toast.makeText(CoPilotActivity.this,
                            "Voice playback error: " + error,
                            Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        // An open tool confirmation ends as a no
        dismissToolConfirmDialog();
        super.onDestroy();
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
        }
        if (ttsManager != null) {
            ttsManager.cleanup();
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
