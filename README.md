# SavIA — Exportación YOLO para QuPath 0.7.0

Extensión nativa Groovy compilada, basada en la plantilla oficial de QuPath.
Exporta parches y etiquetas YOLO de las anotaciones de la imagen activa.

## Compilación y pruebas

Requisitos: JDK 25, acceso a los repositorios Maven en la primera compilación.

```bash
./gradlew clean build
```

JAR instalable: `build/libs/qupath-extension-savia-0.4.0.jar`.
No instalar los JAR `sources` o `javadoc`. Las dependencias de QuPath, Groovy e ImageJ
las aporta QuPath 0.7.0; no se incluyen copias de ellas en el artefacto.

## Instalación y uso

1. Cerrar QuPath y sustituir el JAR anterior de SavIA en la carpeta de extensiones
   por `qupath-extension-savia-0.4.0.jar`; no conservar ambas versiones instaladas.
   También puede instalarse arrastrando el JAR sobre QuPath. Reiniciar para cargar la nueva versión.
2. Abrir la imagen con sus anotaciones.
3. Abrir **Extensions > SavIA > Exportar parches YOLO…**.
4. Seleccionar una carpeta existente con permisos de escritura.
5. Elegir un tamaño cuadrado de parche. El valor inicial es 640 px. Activa
   **Tamaño personalizado** para introducir otro valor.
6. Mantener activado **Generar imágenes de validación** para crear copias con
   cajas verdes e identificadores de clase. La generación es interna: no necesita
   Python, OpenCV, NumPy ni un script externo.
7. Pulsar **Exportar**. Mantener abierta y sin editar la imagen mientras se exporta.

## Calculadora opcional de tamaño

La calculadora precarga la magnificación de los metadatos de la imagen activa
si QuPath dispone de ella. Se puede editar o introducir manualmente. Indica
el tamaño de entrada del encoder en píxeles y su magnificación esperada.
El tamaño recomendado se calcula como tamaño del encoder × magnificación de la
imagen ÷ magnificación del encoder, redondeado al entero más cercano. Pulsa
**Usar tamaño recomendado** para aplicarlo a la exportación.

## Clases para exportar

- **Clases del proyecto** usa las clases definidas en QuPath y las clases que
  tengan asignadas las anotaciones de la imagen. Crea o edita las clases con
  las herramientas de QuPath y asígnalas antes de exportar. SavIA informa
  cuántas anotaciones sin clase omite.
- **Papanicolaou (SavIA)** usa las 34 clases predefinidas y conserva sus
  IDs y carpetas de salida de la versión 0.2.0. El botón de importación
  sigue disponible para agregar ese catálogo al proyecto.

Para clases del proyecto, selecciona una carpeta vacía en la primera
exportación. SavIA guarda `classes.properties` en su raíz con una entrada por
ID YOLO. Los IDs existentes se conservan entre imágenes, y las clases nuevas
se agregan al final. Los parches se guardan en carpetas como `Tumor--2`. SavIA sustituye
los caracteres que no se pueden usar en rutas y conserva las carpetas
`class-<id>` existentes al continuar una exportación.
Conserva el mapa junto al dataset y usa una carpeta distinta para cada modo.

## Importar clases al proyecto

Con un proyecto abierto y editable, pulsar **Agregar clases SavIA al proyecto**.
La extensión agrega las clases que falten del mapa de 34 nombres, conserva otras
clases y los colores existentes, y guarda el proyecto. Se informa cuántas clases
se agregaron y cuántas ya existían. Repetir la operación no genera duplicados.
Las clases quedan disponibles para asignarlas manualmente a anotaciones; el botón
no crea objetos ni reclasifica anotaciones existentes. Los identificadores YOLO
0–33 dependen del mapa compartido, no del orden de la lista en QuPath.

## Imágenes de validación internas

Se lee cada JPEG exportado junto con su TXT YOLO y se escribe una copia en
`validation` con cajas verdes de 2 px e identificadores de clase. Se conserva la
conversión de coordenadas a píxeles y el ajuste a los bordes. La tipografía, el
trazado y la compresión JPEG pueden diferir de OpenCV; no se espera identidad de
píxeles con el antiguo validador Python. La imagen de entrenamiento no se modifica.
Las líneas malformadas, no finitas o con dimensiones no positivas se omiten con
un mensaje. Los fallos de lectura/escritura interrumpen la ejecución con un error.
Esto es una ayuda visual para revisión humana, no una validación semántica de clases.
Se procesa solo el parche nuevo; no se vuelve a recorrer toda la carpeta.

Activar esta opción no regenera automáticamente validaciones de anotaciones que
el registro considera ya procesadas. Para una exportación nueva completa se puede
seleccionar otra carpeta de salida.

El desplazamiento aleatorio por eje está entre cero y el tamaño del parche menos
la dimensión del contenido, ambos incluidos. Un contenido que ocupa todo el eje
no tiene desplazamiento en ese eje. SavIA calcula la distancia de agrupación
como el 62 % del tamaño del parche, redondeado hacia arriba.

Resultados: `<salida>/<clase>/<imagen>/{images,labels,validation}` y
`<salida>/_registros/`. Se exporta únicamente la imagen activa. En el modo Papanicolaou se conservan
las 34 clases y los identificadores del script original. No se modifican las anotaciones.

## Fidelidad y límites conocidos

- Agrupación por clase y distancia a la primera anotación del grupo, sensible al orden.
- Cada parche puede tener varias cajas de una misma clase.
- Los grupos demasiado grandes se exportan individualmente; las anotaciones que
  exceden el tamaño del parche se omiten, igual que en el original.
- El registro omite identificadores ya procesados; cambiar tamaño o distancia fuerza
  el reprocesamiento. No elimina los archivos antiguos. Usar otra carpeta si se desea
  un dataset limpio. Cambios de geometría o clase no invalidan el registro automáticamente.
- Se conserva el comportamiento de bordes: los parches grupales pueden solicitar
  coordenadas negativas y no se ajusta el borde derecho/inferior. La lectura depende
  del servidor de imagen. Los nombres de parches pueden colisionar y sobrescribirse.
- Se conservan las reglas originales ante errores de imagen/etiqueta; revisar el
  registro visible. Una etiqueta fallida puede quedar registrada como procesada.
- Cancelar conserva los archivos ya escritos; no revierte la exportación. La comprobación
  de cancelación ocurre entre parches y entre las etiquetas de la validación.
- Las rutas se eligen en la interfaz. El sistema asigna permisos y grupo.
  Un fallo de la validación
  interrumpe la ejecución con un error explícito y conserva lo ya escrito.
- Los scripts auxiliares de mantenimiento/snapshots no forman parte de esta versión.

## Verificación

JUnit verifica agrupación, margen aleatorio para varios tamaños, normalización YOLO,
exportación JPEG, omisión por registro, reconstrucción al cambiar tamaño, fallback,
configuración y cancelación. Una prueba diferencial ejecuta una copia de referencia
del script en memoria con semilla controlada y compara regiones, JPEG, etiquetas y registros.
Solo sustituye rutas y efectos externos en ese arnés de prueba; no altera el original.

Estas pruebas usan ROI reales de QuPath y un servidor sintético. La instalación visual
 en QuPath y la comparación con una WSI real requieren una comprobación manual posterior.

Las pruebas adicionales verifican dibujo de múltiples cajas, bordes, etiquetas
inválidas, cancelación, preservación del JPEG original y exportación con validación
activada sin Python. También prueban la importación sin duplicados, conservación
de colores y persistencia de las clases al guardar y reabrir un proyecto real de QuPath.
