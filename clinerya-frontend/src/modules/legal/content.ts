export type LegalSection = { title: string; paragraphs?: string[]; items?: string[] };

export type LegalDocument = {
  title: string;
  updatedAt: string;
  intro: string;
  /** Aviso destacado al inicio del documento. */
  highlight: string;
  sections: LegalSection[];
};

export const TERMS_PATH = "/terminos";
export const PRIVACY_PATH = "/privacidad";

const UPDATED_AT = "15 de diciembre de 2026";
// Último día en que el jurado usará el despliegue de prueba.
const EVALUATION_END = "31 de enero de 2027";

// Datos del responsable: se definen al construir (VITE_LEGAL_*) para no publicarlos en el repositorio.
const OWNER_NAME = import.meta.env.VITE_LEGAL_OWNER_NAME?.trim();
const OWNER_ADDRESS = import.meta.env.VITE_LEGAL_OWNER_ADDRESS?.trim();
const CONTACT_EMAIL = import.meta.env.VITE_LEGAL_CONTACT_EMAIL?.trim();

const OWNER =
  OWNER_NAME && OWNER_ADDRESS
    ? `${OWNER_NAME}, con domicilio en ${OWNER_ADDRESS},`
    : "El equipo de desarrollo de Clinerya";
const CONTACT = CONTACT_EMAIL
  ? `escribe a ${CONTACT_EMAIL}`
  : "contacta al equipo de Clinerya por el mismo medio por el que recibiste acceso a la prueba";

export const termsDocument: LegalDocument = {
  title: "Términos y condiciones",
  updatedAt: UPDATED_AT,
  intro:
    "Estos términos regulan el uso de Clinerya, una aplicación web para la gestión clínica y administrativa de clínicas y consultorios. Al crear una cuenta o usar la aplicación aceptas estos términos. Si no estás de acuerdo, no la uses.",
  highlight:
    "El despliegue actual de Clinerya es una prueba. Todos los datos registrados serán eliminados al terminar las pruebas y la evaluación del jurado.",
  sections: [
    {
      title: "1. Despliegue de prueba y eliminación de datos",
      paragraphs: [
        "El despliegue actual de Clinerya es una prueba, disponible únicamente para realizar pruebas y para la evaluación del jurado. No es un servicio comercial definitivo.",
        `La evaluación está prevista hasta el ${EVALUATION_END}. Por lo tanto, los datos serán eliminados al terminar las pruebas y la evaluación del jurado. Esto incluye cuentas de usuario, clínicas, personal, pacientes, citas, expedientes, archivos adjuntos y registros de caja, inventario y contabilidad.`,
        "Después de la eliminación no será posible recuperar la información. Si necesitas conservar algo, guarda tu propia copia antes de que termine la evaluación."
      ],
      items: [
        "Usa datos ficticios. No registres información real de pacientes ni de otras personas.",
        "No uses este despliegue como único expediente clínico ni como único registro contable o fiscal.",
        "El servicio puede cambiar, interrumpirse o reiniciarse sin previo aviso durante las pruebas."
      ]
    },
    {
      title: "2. Qué ofrece Clinerya",
      paragraphs: [
        "Clinerya permite organizar personal, pacientes, citas, expedientes, tratamientos, inventario, caja y contabilidad. Las funciones disponibles dependen de la configuración, del plan y de los permisos de cada usuario.",
        "Clinerya ayuda a documentar y organizar la atención. No ofrece diagnóstico ni consejo médico: las decisiones clínicas corresponden siempre al profesional de salud. No la uses para atender emergencias."
      ]
    },
    {
      title: "3. Cuentas y acceso",
      items: [
        "Debes tener capacidad legal para aceptar estos términos y proporcionar un correo al que tengas acceso.",
        "Eres responsable de proteger tu contraseña y de la actividad realizada desde tu cuenta.",
        "Quien administra la clínica decide a qué personas invita y qué permisos les asigna."
      ]
    },
    {
      title: "4. Uso permitido",
      paragraphs: ["Al usar Clinerya te comprometes a no:"],
      items: [
        "Acceder a información de otras clínicas o personas sin autorización.",
        "Interferir con el servicio, introducir código malicioso o evadir sus controles de seguridad.",
        "Registrar contenido ilícito o datos de terceros que no tengas derecho a usar."
      ]
    },
    {
      title: "5. Información que registras",
      paragraphs: [
        "La información que registras sigue siendo tuya o de tu clínica. Nos autorizas a almacenarla y procesarla solo para operar la aplicación, realizar las pruebas y permitir la evaluación del jurado.",
        "La clínica es responsable de contar con los consentimientos y avisos de privacidad que correspondan a sus pacientes."
      ]
    },
    {
      title: "6. Pagos y servicios de terceros",
      paragraphs: [
        "Algunas funciones se conectan con servicios externos, como pagos, calendario, mensajería e inteligencia artificial. Cada uno se rige por sus propios términos.",
        "Que el despliegue sea una prueba no significa que todo cobro sea simulado: si una clínica conecta una cuenta real de pagos, los cobros pueden mover dinero real. Verifica la configuración antes de generar o pagar un cobro. La eliminación de datos en Clinerya no cancela ni reembolsa operaciones realizadas con terceros.",
        "Las respuestas generadas por inteligencia artificial pueden contener errores y deben ser revisadas por una persona."
      ]
    },
    {
      title: "7. Propiedad intelectual",
      paragraphs: [
        "El software, el diseño y la marca Clinerya pertenecen a sus autores o a quienes les otorgaron licencia. Estos términos solo te permiten usar la aplicación durante las pruebas y la evaluación."
      ]
    },
    {
      title: "8. Disponibilidad y responsabilidad",
      paragraphs: [
        "Por tratarse de una prueba, la aplicación se ofrece tal como está, sin garantía de disponibilidad continua, ausencia de errores o conservación de la información.",
        "En la medida que lo permita la ley, el equipo de Clinerya no responde por daños derivados de usar este despliegue para fines distintos de las pruebas y la evaluación. Nada en estos términos limita derechos o responsabilidades que la ley no permita excluir."
      ]
    },
    {
      title: "9. Suspensión y terminación",
      paragraphs: [
        "Puedes dejar de usar Clinerya en cualquier momento. Podemos suspender cuentas que incumplan estos términos o pongan en riesgo el servicio. El acceso a este despliegue termina cuando concluyan las pruebas y la evaluación del jurado."
      ]
    },
    {
      title: "10. Cambios, ley aplicable y contacto",
      paragraphs: [
        "Si estos términos cambian, publicaremos la nueva versión en esta página con su fecha de actualización.",
        "Se rigen por las leyes de los Estados Unidos Mexicanos. Cualquier controversia se someterá a los tribunales que resulten competentes conforme a la ley.",
        `Para dudas sobre estos términos, ${CONTACT}.`
      ]
    }
  ]
};

export const privacyDocument: LegalDocument = {
  title: "Política de privacidad",
  updatedAt: UPDATED_AT,
  intro:
    "Esta política explica qué datos personales trata Clinerya, para qué los usa y qué opciones tienes, conforme a la Ley Federal de Protección de Datos Personales en Posesión de los Particulares vigente en México.",
  highlight:
    "Este despliegue es una prueba. Usa datos ficticios: toda la información será eliminada al terminar las pruebas y la evaluación del jurado.",
  sections: [
    {
      title: "1. Quién es responsable",
      paragraphs: [
        `${OWNER} es responsable de los datos de las cuentas de usuario de este despliegue de prueba.`,
        "Cada clínica es responsable de los datos de sus pacientes y de su personal. Clinerya los trata por cuenta de la clínica, que debe entregar a sus pacientes su propio aviso de privacidad."
      ]
    },
    {
      title: "2. Qué datos tratamos",
      items: [
        "Cuenta: nombre, correo electrónico, contraseña protegida mediante hash, clínica, función y permisos.",
        "Clínica y personal: datos de contacto, fiscales, horarios y, si se usa el módulo, compensaciones.",
        "Pacientes: identificación, contacto, citas, tratamientos, pagos y consentimientos.",
        "Datos sensibles de salud: antecedentes, notas clínicas, signos vitales, recetas, archivos adjuntos y firmas.",
        "Mensajes: conversaciones con el asistente de la clínica, cuando está activado.",
        "Datos técnicos: registros de actividad y de acceso al expediente, como fecha, usuario y navegador."
      ]
    },
    {
      title: "3. Para qué los usamos",
      items: [
        "Crear y proteger las cuentas, y verificar el correo.",
        "Operar las funciones que la clínica utiliza.",
        "Enviar avisos necesarios del servicio.",
        "Detectar errores, accesos indebidos y riesgos de fraude.",
        "Realizar las pruebas y permitir la evaluación del jurado."
      ],
      paragraphs: ["No vendemos datos personales ni los usamos para publicidad."]
    },
    {
      title: "4. Datos sensibles",
      paragraphs: [
        "Los datos de salud requieren el consentimiento expreso y por escrito de su titular. La clínica debe obtenerlo antes de registrarlos. Durante esta prueba pedimos no registrar datos de salud de personas reales."
      ]
    },
    {
      title: "5. Con quién se comparten",
      paragraphs: [
        "El jurado y el equipo de Clinerya pueden ver la información de este despliegue en la medida necesaria para evaluarlo y operarlo. Además, según las funciones que se activen, se envían los datos necesarios a estos proveedores:"
      ],
      items: [
        "Alojamiento: Amazon Web Services, en servidores ubicados en Estados Unidos.",
        "Pagos: Pey (cobros CoDi) y Stripe (suscripciones).",
        "Calendario: Google Calendar, si un usuario conecta su cuenta.",
        "Mensajería: WhatsApp (Meta), Telegram y el proveedor de correo electrónico.",
        "Inteligencia artificial: Google Gemini, DeepSeek u OpenRouter, según el proveedor que elija la clínica. Reciben los mensajes de la conversación; OpenRouter puede reenviarlos a otros proveedores de modelos.",
        "Tipografías: Google Fonts, que recibe la dirección IP del navegador al cargar la página."
      ]
    },
    {
      title: "6. Transferencias fuera de México",
      paragraphs: [
        "La aplicación y su base de datos se alojan en Estados Unidos. Algunos de los demás proveedores también pueden procesar datos fuera de México, conforme a sus propias políticas. También podemos entregar información cuando una autoridad competente lo exija conforme a la ley."
      ]
    },
    {
      title: "7. Cookies y almacenamiento del navegador",
      paragraphs: [
        "Usamos una cookie necesaria para mantener la sesión. También guardamos en tu navegador el acceso de la sesión, tu perfil, tus preferencias y borradores de notas clínicas. No usamos cookies publicitarias.",
        "Cierra la sesión y borra los datos del sitio si usas un equipo compartido."
      ]
    },
    {
      title: "8. Conservación y eliminación",
      paragraphs: [
        `Conservaremos los datos solo mientras duren las pruebas y la evaluación del jurado, previstas hasta el ${EVALUATION_END}. Al terminar, serán eliminados y no podrán recuperarse.`,
        "La información enviada a proveedores externos, o guardada en tu propio navegador, no se borra con esa eliminación: se rige por las políticas de cada proveedor y por la configuración de tu navegador."
      ]
    },
    {
      title: "9. Seguridad",
      paragraphs: [
        "Aplicamos permisos por usuario y clínica, registro de accesos al expediente y cifrado de las notas y la historia clínica en la base de datos. Ningún sistema es completamente seguro, y este sigue en pruebas."
      ]
    },
    {
      title: "10. Tus derechos",
      paragraphs: [
        "Puedes solicitar el acceso, la rectificación o la cancelación de tus datos, oponerte a su tratamiento (derechos ARCO) o revocar tu consentimiento. Atenderemos tu solicitud en los plazos que marca la ley.",
        `Si eres paciente, dirige la solicitud a tu clínica. Si tienes una cuenta en Clinerya, ${CONTACT}, indicando tu nombre, el correo de la cuenta y lo que solicitas.`,
        "Si consideras que tu derecho no fue respetado, puedes acudir a la Secretaría Anticorrupción y Buen Gobierno."
      ]
    },
    {
      title: "11. Cambios a esta política",
      paragraphs: ["Publicaremos cualquier cambio en esta página con su fecha de actualización."]
    }
  ]
};
