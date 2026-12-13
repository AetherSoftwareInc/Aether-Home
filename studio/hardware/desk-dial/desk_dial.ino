const int encoderA = 2;
const int encoderB = 3;
const int buttonPin = A0;
const int leds[] = {4, 5, 6, 7, 8, 9, 10, 11};

int previousA = HIGH;
int previousButton = HIGH;
unsigned long lastTurn = 0;
unsigned long lastPress = 0;
unsigned long lastStatus = 0;
char command[24];
unsigned int used = 0;

void displayFocus(int percent) {
  const int count = constrain((percent * 8 + 99) / 100, 0, 8);
  for (int i = 0; i < 8; ++i) digitalWrite(leds[i], i < count ? HIGH : LOW);
}

void setup() {
  pinMode(encoderA, INPUT_PULLUP);
  pinMode(encoderB, INPUT_PULLUP);
  pinMode(buttonPin, INPUT_PULLUP);
  for (int pin : leds) pinMode(pin, OUTPUT);
  Serial.begin(115200);
}

void loop() {
  const unsigned long now = millis();
  const int a = digitalRead(encoderA);
  if (previousA == HIGH && a == LOW && now - lastTurn > 20) {
    Serial.println(digitalRead(encoderB) == HIGH ? "VOL+" : "VOL-");
    lastTurn = now;
  }
  previousA = a;

  const int button = digitalRead(buttonPin);
  if (previousButton == HIGH && button == LOW && now - lastPress > 60) {
    Serial.println("PRESS");
    lastPress = now;
  }
  previousButton = button;

  while (Serial.available()) {
    const char incoming = Serial.read();
    if (incoming == '\n') {
      command[used] = '\0';
      if (strncmp(command, "FOCUS ", 6) == 0) {
        displayFocus(constrain(atoi(command + 6), 0, 100));
        lastStatus = now;
      }
      used = 0;
    } else if (incoming != '\r' && used < sizeof(command) - 1) {
      command[used++] = incoming;
    }
  }
  if (now - lastStatus > 15000) displayFocus(0);
}
