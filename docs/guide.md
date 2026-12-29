# Claude · Guide détaillé

[Retour à l’accueil](../README.md)

## Installation

[Dernière version](https://github.com/anderson76389/IA-Locale-Studio/releases/latest) · [Toutes les Releases](https://github.com/anderson76389/IA-Locale-Studio/releases)

Dans **Assets**, choisis le fichier de ton appareil. Les archives « Source code » contiennent le code du projet.

| Appareil | Fichier à choisir | Premier lancement |
| --- | --- | --- |
| Android 8+ · ARM64 ou x86-64 | `IA-Locale-Studio.apk` | Ouvre **Choisir un modèle → Bibliothèque Hugging Face**, puis télécharge un modèle. Tu peux aussi importer ton propre GGUF. |
| Windows x64 | `IA-Locale-Studio.exe` | Place le fichier dans un dossier dédié et lance-le. Le Studio s’ouvre dans ton navigateur. |
| Linux x64 | `IA-Locale-Studio-Linux` | Exécute `chmod +x IA-Locale-Studio-Linux`, puis `./IA-Locale-Studio-Linux`. |

## Les cinq ateliers

| Atelier | Sur téléphone | Sur PC |
| --- | --- | --- |
| Texte | Conversation avec un GGUF local | Conversation avec Ollama |
| Code | Écriture et explication de code | Assistance au code avec Ollama |
| Image | Illustration vectorielle rendue en PNG, 768 × 768 | Workflow image ComfyUI |
| Vidéo | Animation H.264 de trois secondes | Workflow vidéo ComfyUI |
| Musique | Mélodie instrumentale exportable en WAV | Workflow audio ComfyUI |

**Sur Android**, le téléphone exécute le modèle sur son CPU. Le menu **☰** donne accès aux ateliers et à leur historique. Retrouve une discussion par son titre ou maintiens le doigt dessus pour la supprimer. La bibliothèque propose trois modèles pour démarrer. **Rechercher** permet aussi de parcourir les dépôts GGUF publics de Hugging Face et de choisir un fichier selon sa taille. Le téléchargement initial demande Internet. Un modèle installé fonctionne hors ligne.

**Sur PC**, installe Ollama ou ComfyUI avec les modèles correspondant aux ateliers que tu utilises. Pour importer ton propre GGUF, démarre Ollama et ouvre **Bibliothèque de modèles → Importer un fichier GGUF depuis ce PC**. Choisis un nom disponible, puis sélectionne le modèle dans Texte ou Code après confirmation. Le [guide PC](../desktop/README.md) détaille la configuration de chaque moteur.

<p align="center"><img src="images/interface-pc.jpg" width="820" alt="Capture de l’atelier Texte dans le navigateur sur PC"></p>

Sur grand écran, la barre latérale regroupe les discussions récentes et épinglées. **Ctrl + K** lance une recherche, **Ctrl + ,** ouvre les réglages et **Ctrl + Maj + O** démarre une nouvelle discussion. Si un brouillon est en cours, ce dernier raccourci demande confirmation.

Avec **+**, joins des fichiers à ta demande. La croix à côté d’un nom retire uniquement ce fichier. **Échap** referme le panneau ouvert et ramène le focus sur son bouton.

## Mise à jour intégrée

Une bannière apparaît lorsqu’une version numérotée plus récente est détectée. La recherche automatique au démarrage est désactivable dans **Paramètres → Mises à jour** ; le téléchargement et l’installation restent volontaires. Le fichier est vérifié par SHA-256. Sur PC, les modèles et l’historique sont conservés dans le même dossier de données. Sur Android, l’identifiant, le numéro de version et le certificat de signature doivent correspondre avant de lancer l’installateur système. En cas de signature différente, l’application bloque l’installation : **ne désinstallez pas Claude pour contourner ce refus**. Une clé de signature pérenne doit être configurée dans les secrets GitHub avant de pouvoir garantir les mises à jour Android successives. [Configuration unique de la signature Android](ANDROID_SIGNING.md).

## Vérification des téléchargements

Chaque release regroupe les trois exécutables et leur fichier `SHA256SUMS.txt`. Lorsque la clé Android de publication est absente, la préversion utilise une signature de test. Android peut alors refuser une mise à jour par-dessus une ancienne installation.

[Consulter les tests Android, Windows et Linux](https://github.com/anderson76389/IA-Locale-Studio/actions/workflows/desktop.yml)

## Interface mobile

Navigation par historique, cinq ateliers accessibles dans le panneau latéral, accueil épuré, sélecteur de modèles locaux et barre de saisie compacte. L'organisation s'inspire d'[Agora](https://github.com/newo-ether/Agora), sans embarquer son APK ni utiliser ses services. Les créations et discussions restent dans le stockage local.

## Identité visuelle

Les icônes de lancement violettes du Studio restent verrouillées dans `branding/locked-icons.json`. L’accueil du chat affiche le symbole de Claude depuis les ressources locales. Claude est une marque d’Anthropic. Le Studio est un projet indépendant, sans affiliation avec Anthropic. Il utilise le modèle installé sur ton appareil et ne se connecte pas au service Claude.

## Personnalisation de l’IA

- **Apparence** : clair, sombre ou sombre OLED (fond noir), préférences locales.
- **Mémoire de l’IA** : informations éditables et désactivables, ajout explicite dans les réglages ou par `Souviens-toi que…` / `/memoriser`. Injection bornée dans les prochaines demandes Texte/Code ; aucune extraction automatique de l’ensemble de l’historique.
- **Compétences** : instructions Markdown créées/importées localement. Un import est désactivé jusqu’à validation.
- **Plugins** : `/calcul 2+3*4`, `/date`, `/texte un texte`, commandes JSON déclaratives `{ "command": "maj", "operation": "upper" }`. Opérations autorisées : `upper`, `lower`, `trim`, `count`, `reverse`. Pas d'exécution de code externe, de compatibilité MCP générale ou de commande automatique du modèle.
- **WebUI** : PC sur localhost:1420 ; Android, démarrage volontaire depuis les paramètres sur 127.0.0.1:1420, accès par jeton privé révocable. Le navigateur mobile commande le moteur local et les cinq ateliers. Pas d’accès LAN ni de service Android permanent en arrière-plan.

La mémoire et les compétences restent sur chaque appareil ; aucun compte ou service de synchronisation n’est ajouté. Supprimer une mémoire ne supprime pas les anciennes discussions ni les sauvegardes déjà exportées.

Le bandeau de mise à jour apparaît uniquement lorsqu’une version plus récente est disponible (ou lors de son téléchargement/installation). Le statut de recherche reste dans les paramètres. Les vérifications réseau sont relancées au retour de la connexion, sans interrompre le calcul local. Une différence de certificat Android annoncée par la release est signalée avant de télécharger l’APK.

## Assistant matériel et démarrage local (PC)

Les mesures distinguent VRAM dédiée confirmée (NVIDIA, AMD sysfs, registre pilote Windows lorsque disponible) et RAM système. Une estimation prudente propose des modèles Texte/Code et des paramètres de contexte, applicables uniquement sur demande. Le moteur doit confirmer l'accélération : aucune capacité GPU n'est déduite du nom seul. Le bouton de démarrage d'Ollama utilise uniquement un exécutable déjà installé et le port local 11434, sans arrêter un service existant. Une installation portable peut être placée dans `engines/ollama/` ; ses modèles vont dans `data/models/ollama/`. Les moteurs déjà installés conservent leur dossier. Sous Windows x64, si aucun Ollama n'est installé, **Installer Ollama dans Claude** propose la dernière release stable officielle, sa taille et le complément ROCm optionnel pour AMD. Après confirmation, les archives ZIP sont téléchargées et vérifiées par SHA-256, puis extraites dans un dossier temporaire protégé contre les chemins dangereux. Le moteur portable est installé dans `engines/ollama/` uniquement après vérification ; il n'est pas lancé automatiquement. Le téléchargement peut être annulé, mais la reprise après interruption n'est pas encore implémentée. Sous Linux x64, le même assistant Ollama télécharge les archives officielles tar.zst (complément ROCm facultatif) si zstd est installé dans /usr/bin ou /bin. Claude vérifie les empreintes, contrôle chaque entrée, conserve la structure bin/lib et les seuls liens de bibliothèques internes, refuse les poids de modèles et publie le moteur sans écrasement. Aucun accès root ni script distant. ComfyUI sous Linux dispose aussi d'un assistant avec environnement Python isolé (voir ci-dessous). La compatibilité et la fluidité sur GPU physiques restent à valider.

## ComfyUI local et atelier Image simplifié

Dans les ateliers Image, Vidéo et Musique, Claude détecte les installations ComfyUI préparées dans `engines/` : archives Windows officielles `ComfyUI_windows_portable`, `ComfyUI_windows_portable_amd`, `ComfyUI_windows_portable_intel` (ou `comfyui-portable`), et installation manuelle Windows/Linux `engines/ComfyUI` avec `.venv` ou `venv`. Le démarrage explicite est réservé au port local 8188, sans arrêter un service existant. Les nœuds tiers sont désactivés par défaut ; leur activation requiert un choix volontaire. Les nœuds API externes sont désactivés, mais ces réglages ne constituent pas une isolation réseau du moteur. Sous Windows x64, un assistant propose le paquet portable officiel AMD, NVIDIA ou Intel après choix explicite. Il vérifie la taille et le SHA-256 annoncés par GitHub et extrait dans un dossier temporaire via le tar système Windows (libarchive, conversion 7z vers un flux tar validé par Claude). Les fichiers du dossier models et les poids safetensors/GGUF/CKPT sont exclus. L'installation n'écrase aucun moteur existant, ne lance aucun script du paquet, et ne télécharge aucun modèle. Le démarrage reste volontaire. Un Windows récent avec tar.exe et un pilote GPU compatible sont nécessaires ; l'installation manuelle reste disponible. Les journaux de démarrage sont limités à 2 Mio chacun dans `data/logs/`.

L'atelier Image propose un mode simple : détecter les checkpoints safetensors via le moteur local, choisir un modèle SD 1.5 / SDXL compatible, une taille carrée de 512, 768 ou 1024 pixels, puis générer avec un workflow standard de sept nœuds. Ce mode ne certifie pas la compatibilité des modèles détectés. Les workflows JSON personnalisés restent disponibles pour tous les ateliers médias ; aucune génération vidéo ou musicale n'est annoncée sans workflow compatible.

## Modes simples des trois ateliers média (PC)

Le mode simple est proposé par défaut, avec un interrupteur pour revenir à l'import JSON avancé. Image : SD 1.5 / SDXL (512–1024 px). Vidéo : Wan 2.1 T2V 1.3B, 2/3/5 secondes à 12, 16 ou 24 images/s, 480×480 ou 832×480, MP4 sans son. Musique : ACE-Step v1 3.5B, 10/20/30/60 secondes, style et paroles facultatives, FLAC. Les fichiers attendus et les nœuds nécessaires sont vérifiés dans ComfyUI avant de soumettre les workflows. Les modèles doivent être téléchargés séparément ; aucune inférence cloud ni téléchargement caché. Les sorties compatibles se prévisualisent dans Claude. Références de workflows : [Wan 2.1](https://github.com/Comfy-Org/workflow_templates/blob/main/templates/text_to_video_wan.json), [ACE-Step v1](https://github.com/Comfy-Org/workflow_templates/blob/main/templates/audio_ace_step_1_t2a_instrumentals.json). Les tests simulés vérifient les graphes, la soumission et l'interface, pas les performances sur GPU physique. Android conserve ses ateliers légers existants ; les modèles PC ne sont pas embarqués dans l'APK.

**Choix des modèles :** aucun poids d'IA préinstallé, imposé ou téléchargé automatiquement. La bibliothèque et les téléchargements de modèles restent sous le contrôle de l'utilisateur. Les modes simples visent les architectures indiquées ; le mode avancé reste disponible pour les autres modèles.

## Assistant ComfyUI Linux x64

Le moteur Linux est installé volontairement dans `engines/ComfyUI`, avec le code officiel ComfyUI v0.47.0 (commit `4ff9e8438fef74e5953a852e9ce22b738f0c837a` vérifié après récupération Git). Prérequis : Git système, Python 3.12–3.14 avec venv/ensurepip, pilote GPU compatible, place disque et connexion pour l'installation. PyTorch stable est choisi depuis son index officiel ROCm 7.2, CUDA 13.0 ou XPU ; les dépendances ComfyUI sont installées en roues binaires depuis PyPI dans `.venv` (résolution des versions par pip, pas un verrouillage complet des dépendances). Aucun sudo, script shell distant, nœud tiers ou modèle. Le volume total du téléchargement Linux dépend des paquets résolus et n'est pas annoncé à tort comme une taille fixe. Le bouton affiche les étapes réelles, permet l'annulation, vérifie le commit, les dépendances et la présence du backend PyTorch. La disponibilité réelle du GPU est consignée dans le journal ; elle ne constitue pas un benchmark. Les environnements Python n'étant pas relogeables, un dossier incomplet reste marqué et non lançable en cas d'échec. Le renommer ou le supprimer manuellement avant un nouvel essai. Aucun dossier existant n'est écrasé ni supprimé. Les modèles sont toujours choisis et ajoutés par l'utilisateur.

## Gestion de la mémoire des moteurs PC

Dans Performances → Mémoire des moteurs, actualisez manuellement les modèles locaux Ollama chargés et leurs tailles/VRAM rapportées par Ollama (`/api/ps`, vérifiées contre les modèles locaux). Déchargez un modèle choisi via la requête officielle `keep_alive: 0`, sans supprimer ses fichiers ; l'interface distingue une demande acceptée d'un modèle réellement absent de l'inventaire. ComfyUI peut libérer les modèles et caches via `/free` uniquement si sa file est inactive lors du contrôle. Ces opérations sont authentifiées, volontaires et sérialisées avec les générations Claude ; aucun arrêt de serveur, interruption globale de workflow, téléchargement ou suppression de modèle. Un client externe peut soumettre une tâche entre le contrôle de file et la demande ; aucune isolation exclusive du moteur partagé n'est garantie. Aucun gain RAM/VRAM chiffré sans mesure physique. Les mesures de modèles chargés ne sont pas interrogées en permanence.

## Continuer une réponse interrompue sur PC

Après un arrêt de Texte ou Code, si une réponse partielle de 128 Kio maximum a été reçue, Claude propose « Continuer la réponse ». Le même modèle local reçoit la demande originale, son contexte et le texte partiel, puis génère une suite. Ce n'est pas une pause/reprise du calcul GPU ni une restauration du cache KV : des répétitions ou écarts restent possibles. La réponse finale est enregistrée comme un seul échange, sans la consigne technique de continuation. La reprise reste en mémoire du serveur jusqu'à une nouvelle tâche, une nouvelle discussion, la suppression de la discussion concernée ou la fermeture du serveur. Aucun fichier de modèle n'est téléchargé. Les ateliers média ne proposent pas cette commande ; leur moteur ne fournit pas un checkpoint universel de génération.

## Affichage progressif sur Windows et Linux

Pendant une réponse Texte ou Code, le navigateur demande uniquement les nouveaux caractères au serveur local. Si tu remontes dans la discussion, la lecture reste à ta position. La flèche vers le bas permet de revenir à la réponse en cours. À la fin du calcul, le serveur fournit le texte complet pour la mise en forme et l’export.

## Performances Android adaptatives

Dans Paramètres → Performances, le mode Automatique (par défaut) réserve jusqu'à trois threads CPU pour l'inférence, Économie jusqu'à deux, Rapide jusqu'à quatre. Le mode économie d'énergie et la pression thermique Android réduisent ces limites au démarrage de chaque requête, y compris depuis WebUI. À partir de quatre cœurs logiques, la limite de calcul laisse deux cœurs disponibles pour l’interface et le système. Les tâches de calcul en attente se mettent en veille, y compris en mode Rapide. À un seul thread, le chemin interne éprouvé reste utilisé. Le prompt complet est traité par llama.cpp en une seule opération logique avec micro-lots de 128–256 tokens, sans réduction de la fenêtre de contexte ni des limites de réponse. Le test WebUI vérifie deux inférences réelles et consigne leurs temps de préremplissage ; le benchmark des prompts très longs sur appareil physique reste à effectuer. L’application regroupe les nouveaux fragments pendant 120 à 350 ms selon le mode et présente le premier dès le prochain rafraîchissement disponible. Le cache de petits modèles est limité à 15 s en Automatique et 30 s en Rapide, désactivé en Économie, sous pression thermique, en arrière-plan ou pendant les créations média. Les mesures RAM système sont prises à l'ouverture du panneau, sans surveillance permanente. L'inférence reste CPU ; aucun modèle, pilote ni GPU fictif n'est ajouté. Les mesures de fluidité et de consommation sur appareil physique restent nécessaires.

## Discussions et outils de création

- **Historique** ouvre le panneau latéral. Sur PC, recherchez une demande dans les titres et les messages envoyés. Dépliez une discussion pour l’épingler ou la reprendre. Le panneau affiche les 30 derniers échanges lors de la reprise. Sur Android, maintenez le doigt sur le titre pour épingler ou supprimer.
- **Texte et Code** mémorisent séparément le choix du modèle. Sur PC, les préférences et les identifiants épinglés dépendent du navigateur et de l’adresse locale. Les brouillons restent dans l’onglet. Déposez des fichiers dans le formulaire, puis utilisez Ctrl + Entrée pour envoyer.
- **Éditeur de code** ouvre jusqu’à 24 fichiers UTF-8 totalisant 96 Kio. Relisez le texte avant de l’insérer dans la demande. Les blocs de code peuvent être copiés ou modifiés sans exécution. Le rendu prend en charge les titres, le gras, les listes simples et le code.
- **Image** propose le carré, le portrait et le paysage. **Vidéo** propose 12, 16 ou 24 images par seconde. Une cadence plus élevée augmente le nombre de trames à calculer. **Musique** permet de choisir un style ou de le décrire librement.
- **Performances PC** affiche les mesures disponibles toutes les 20 secondes lorsque la fenêtre est visible. Le CPU nécessite deux échantillons. La taille sur disque sert de repère et la consommation réelle dépend aussi du contexte et du moteur. Ollama reçoit une demande de libération immédiate par défaut, avec un délai facultatif de 1 ou 5 minutes.
- **Téléchargement Android** conserve la partie reçue après une pause. Sélectionnez le même fichier dans Hugging Face puis choisissez Reprendre. Si le serveur ignore la reprise, le transfert recommence. Le studio vérifie la taille, la signature GGUF et l’empreinte SHA-256 du fichier complet. Vous pouvez effacer la partie reçue depuis la même fiche.

## Interface de conversation

Sur PC, ouvrez **Modèles** pour retrouver la bibliothèque ou **Historique** pour reprendre un fil. En mode Texte, Entrée envoie la demande avec un clavier et un pointeur précis. Maj + Entrée ajoute une ligne. Ctrl + Entrée ou Cmd + Entrée fonctionne aussi dans les autres ateliers.

**Modifier** remet la question dans le champ de saisie. **Régénérer** repose la demande dans une nouvelle discussion après confirmation. L’ancienne réponse reste dans l’historique. Sur PC, les anciennes pièces jointes ne sont pas resélectionnées. **Exporter la discussion** télécharge les échanges chargés dans l’onglet au format texte.

Sur Android, les boutons sous les réponses permettent de copier, modifier la question ou relancer une demande. La taille des messages se règle dans **Paramètres → Apparence**. Dans la WebUI du téléphone, les réponses Texte et Code apparaissent au fil du calcul. Tu peux remonter la discussion ou rédiger ta prochaine question pendant la génération. Le navigateur conserve un brouillon par atelier dans l’onglet. Les opérations de génération restent locales.
