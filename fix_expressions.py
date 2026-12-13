import re
with open(r'C:/Users/naudc/AndroidStudioProjects/Orbit/app/src/main/java/com/example/companion2/SettingsScreen.kt', 'r', encoding='utf-8') as f:
    text = f.read()

text = re.sub(
    r'"Nod" to "nod", "Shake head" to "shake_head", "Happy" to "happy",\s*"Sad" to "sad", "Curious" to "curious", "Look away" to "look_away"',
    '"Hochement" to "nod", "Secouer la tête" to "shake_head", "Joyeux" to "happy",\n            "Triste" to "sad", "Curieux" to "curious", "Regarder ailleurs" to "look_away"',
    text
)

with open(r'C:/Users/naudc/AndroidStudioProjects/Orbit/app/src/main/java/com/example/companion2/SettingsScreen.kt', 'w', encoding='utf-8') as f:
    f.write(text)

print("Fixed expressions!")
