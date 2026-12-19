<div align="center">

<img src="desktop/web/studio-icon.svg" width="72" alt="">

# IA Locale Studio

**Discute avec ton IA, écris du code et crée des images, des vidéos ou de la musique sur Android, Windows et Linux.**

[**Télécharger la dernière version**](https://github.com/anderson76389/IA-Locale-Studio/releases/latest) · [Guide de démarrage](docs/guide.md) · [Toutes les versions](https://github.com/anderson76389/IA-Locale-Studio/releases)

<img src="docs/images/interface-pc.jpg" width="820" alt="Conversation avec un modèle local sur PC">

</div>

IA Locale Studio te laisse choisir le modèle qui tourne sur ton appareil. Importe un fichier GGUF ou télécharge un modèle depuis la bibliothèque. Une fois le moteur et les modèles installés, tu peux travailler hors ligne, sans compte ni clé API. Tes conversations, tes préférences et tes créations restent sur l’appareil.

## Télécharger et démarrer

| Plateforme | Téléchargement direct | Premier lancement |
| --- | --- | --- |
| Android 8+ · ARM64 ou x86-64 | [IA-Locale-Studio.apk](https://github.com/anderson76389/IA-Locale-Studio/releases/latest/download/IA-Locale-Studio.apk) | Installe l’APK et ouvre **Choisir un modèle**. |
| Windows x64 | [IA-Locale-Studio.exe](https://github.com/anderson76389/IA-Locale-Studio/releases/latest/download/IA-Locale-Studio.exe) | Place le fichier dans un dossier dédié et lance-le. |
| Linux x64 | [IA-Locale-Studio-Linux](https://github.com/anderson76389/IA-Locale-Studio/releases/latest/download/IA-Locale-Studio-Linux) | Exécute `chmod +x IA-Locale-Studio-Linux`, puis `./IA-Locale-Studio-Linux`. |

Sur PC, le Studio s’ouvre dans le navigateur à l’adresse [localhost:1420](http://localhost:1420). Les modèles sont à installer séparément. Le Studio ne télécharge aucun modèle sans ton accord.

## Quel modèle choisir ?

**Sur Android**, commence avec SmolLM2 pour découvrir l’application, Qwen2.5 pour discuter ou Qwen2.5-Coder pour programmer. Tu peux aussi chercher un GGUF sur Hugging Face ou utiliser **Importer un modèle GGUF**. Le calcul se fait sur le processeur du téléphone avec llama.cpp.

**Sur PC**, lance Ollama et ouvre **Bibliothèque de modèles**. Pour utiliser un fichier que tu possèdes déjà, choisis **Importer un fichier GGUF depuis ce PC**, donne-lui un nom et clique sur **Importer**. Sélectionne ensuite le modèle dans Texte ou Code. Tu peux aussi installer un modèle par son nom Ollama.

L’import direct accepte les GGUF v2 et v3 en un seul fichier. La compatibilité dépend de l’architecture du modèle, du moteur et de la mémoire disponible. Un petit modèle quantifié en Q4 constitue un bon point de départ. Sur PC, prévois jusqu’à deux fois la taille du fichier en espace libre pour la copie temporaire et le stockage Ollama.

## Cinq ateliers

| Atelier | Android | Windows et Linux |
| --- | --- | --- |
| Texte | Chat local et réponses progressives | Chat avec Ollama |
| Code | Écriture et explication de code | Assistant de programmation avec Ollama |
| Image | Illustration vectorielle exportée en PNG | Génération d’images avec ComfyUI |
| Vidéo | Animation H.264 de trois secondes | Workflow vidéo ComfyUI |
| Musique | Mélodie instrumentale en WAV | Workflow audio ComfyUI |

Sur Android, le modèle de langage décrit une scène ou une partition que le téléphone transforme en fichier. Sur PC, les ateliers créatifs utilisent ComfyUI avec les modèles et les workflows adaptés.

## Retrouver son travail

Reprends une discussion dans l’historique, joins des fichiers à ta demande et personnalise les réponses avec des instructions et une mémoire que tu peux modifier ou désactiver. Les appareils fonctionnent indépendamment, sans synchronisation automatique.

Internet sert à rechercher et télécharger des modèles, à installer les moteurs et à vérifier les mises à jour. La vérification automatique se désactive dans **Paramètres → Mises à jour**. Sur PC, utilise uniquement des workflows et des extensions de confiance, car ils peuvent contacter des services externes.

[Guide complet](docs/guide.md) · [Configuration PC](desktop/README.md) · [Fonctionnement Android](android/README.md) · [Tests et compilations](https://github.com/anderson76389/IA-Locale-Studio/actions/workflows/desktop.yml)

L’application porte le nom « Claude » sur l’appareil. IA Locale Studio est un projet indépendant, sans affiliation avec Anthropic ou OpenAI. Aucun modèle Claude ou ChatGPT n’est inclus.
